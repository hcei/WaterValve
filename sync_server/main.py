"""
河滴答@一键开阀器 — 设备列表云端同步服务 (PythonAnywhere 版)

Flask WSGI 应用，适配 PythonAnywhere 免费托管。
按 userId 存取设备列表，JSON 文件持久化。

部署平台: PythonAnywhere.com (免费，无需信用卡)

API:
    GET  /              → 健康检查
    GET  /api/health    → 健康检查
    GET  /api/devices/{userId}   → 获取设备列表
    POST /api/devices/{userId}   → 全量替换设备列表

    GET  /api/update/info              → 自定义更新信息（主源）
    GET  /api/download/apk/<filename>  → 本地 APK 流式下载
    POST /api/admin/upload-apk         → 上传 APK（X-Admin-Key 认证）
    POST /api/admin/update-info        → 更新 update_info.json（X-Admin-Key 认证）

    GET  /api/release/latest  → GitHub Release 元数据代理（回退）
    GET  /api/release/apk     → GitHub Release APK 流式代理（回退）

鉴权:
    - 设备同步接口 /api/devices/*：配置 SYNC_AUTH_TOKEN 后需携带请求头
      X-App-Token=<SYNC_AUTH_TOKEN>；未配置时全部放行（灰度期）。
    - 管理接口 /api/admin/*：需 X-Admin-Key=<UPDATE_ADMIN_KEY>。
    - 两个密钥均支持写入同目录 .env 文件（KEY=VALUE 每行一条）。
"""

import json
import os
import re
import secrets
import time
from functools import lru_cache
from pathlib import Path
from typing import Any

import requests
from flask import Flask, Response, jsonify, request, send_file
from werkzeug.utils import secure_filename

# ── 配置 ──────────────────────────────────────────────

DATA_DIR = Path(__file__).parent / "data"
DATA_FILE = DATA_DIR / "devices.json"

# 应用更新：本地 APK 存储 + 自定义更新信息
APK_DIR = DATA_DIR / "apks"
UPDATE_INFO_FILE = DATA_DIR / "update_info.json"
# 管理接口密钥（PythonAnywhere Web Tab 环境变量配置）
# 优先从 .env 文件读取（PythonAnywhere 免费版无环境变量界面）
_env_file = Path(__file__).parent / ".env"
if _env_file.exists():
    for line in _env_file.read_text(encoding='utf-8').splitlines():
        line = line.strip()
        if line and '=' in line and not line.startswith('#'):
            k, v = line.split('=', 1)
            os.environ.setdefault(k.strip(), v.strip())
ADMIN_KEY = os.environ.get("UPDATE_ADMIN_KEY", "")
MAX_APK_BYTES = 80 * 1024 * 1024  # 80MB 上限，防误传大文件

# 设备同步接口共享密钥（与客户端 Constants.SYNC_AUTH_TOKEN 同值）。
# 灰度策略：未配置（空串）时接口不校验，行为与历史版本一致。
# 可写入 .env 文件：SYNC_AUTH_TOKEN=<32位hex>
SYNC_AUTH_TOKEN = os.environ.get("SYNC_AUTH_TOKEN", "")

app = Flask(__name__)


# ── 鉴权 ──────────────────────────────────────────────

@app.before_request
def check_sync_auth():
    """设备同步接口鉴权：仅 /api/devices/* 校验 X-App-Token，其余路径放行。"""
    if not SYNC_AUTH_TOKEN:
        return None  # 灰度期：服务器未配置密钥，直接放行
    if request.path.startswith("/api/devices/"):
        if request.headers.get("X-App-Token") != SYNC_AUTH_TOKEN:
            return jsonify({"error": "unauthorized"}), 401
    return None


# ── 数据层 ────────────────────────────────────────────

def _ensure_data_dir() -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)


def _load_all() -> dict[str, list[dict[str, Any]]]:
    _ensure_data_dir()
    if not DATA_FILE.exists():
        return {}
    try:
        with open(DATA_FILE, "r", encoding="utf-8") as f:
            return json.load(f)
    except (json.JSONDecodeError, OSError):
        return {}


def _save_all(data: dict[str, list[dict[str, Any]]]) -> None:
    _ensure_data_dir()
    # 原子写：先写临时文件再 os.replace 覆盖，避免进程中断写坏 devices.json
    tmp_file = DATA_DIR / "devices.json.tmp"
    with open(tmp_file, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    os.replace(tmp_file, DATA_FILE)


# ── 应用更新：辅助函数 ──────────────────────────────

def _ensure_apk_dir() -> None:
    APK_DIR.mkdir(parents=True, exist_ok=True)


def _load_update_info() -> dict[str, Any] | None:
    """读取本地 data/update_info.json。文件不存在或损坏返回 None。"""
    if not UPDATE_INFO_FILE.exists():
        return None
    try:
        with open(UPDATE_INFO_FILE, "r", encoding="utf-8") as f:
            return json.load(f)
    except (json.JSONDecodeError, OSError):
        return None


def _save_update_info(data: dict[str, Any]) -> None:
    """原子写 update_info.json：临时文件 + rename，避免写一半被读到。"""
    _ensure_data_dir()
    tmp = UPDATE_INFO_FILE.with_suffix(".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    tmp.replace(UPDATE_INFO_FILE)


def _check_admin() -> tuple[bool, str]:
    """校验 X-Admin-Key。返回 (ok, error_msg)。时序安全比较。"""
    if not ADMIN_KEY:
        return False, "管理接口未配置 UPDATE_ADMIN_KEY"
    key = request.headers.get("X-Admin-Key", "")
    if not secrets.compare_digest(key, ADMIN_KEY):
        return False, "密钥无效"
    return True, ""


# ── CORS 支持 ─────────────────────────────────────────

@app.after_request
def add_cors(response):
    response.headers["Access-Control-Allow-Origin"] = "*"
    response.headers["Access-Control-Allow-Methods"] = "GET, POST, OPTIONS"
    response.headers["Access-Control-Allow-Headers"] = "Content-Type, X-Admin-Key, X-App-Token"
    return response


# ── API ───────────────────────────────────────────────

@app.route("/", defaults={"path": ""})
@app.route("/<path:path>", methods=["OPTIONS"])
def handle_options(path):
    return "", 204


@app.route("/")
@app.route("/api/health")
def health():
    return jsonify({"status": "ok", "service": "device-sync"})


@app.route("/api/devices/<user_id>", methods=["GET"])
def get_devices(user_id: str):
    if not user_id.strip():
        return jsonify({"error": "userId 不能为空"}), 400
    all_data = _load_all()
    return jsonify(all_data.get(user_id, []))


@app.route("/api/devices/<user_id>", methods=["POST"])
def save_devices(user_id: str):
    if not user_id.strip():
        return jsonify({"error": "userId 不能为空"}), 400

    try:
        payload = request.get_json(force=True)
    except Exception:
        return jsonify({"error": "JSON 解析失败"}), 400

    if isinstance(payload, list):
        devices = payload
    elif isinstance(payload, dict) and "devices" in payload:
        devices = payload["devices"]
    else:
        return jsonify({"error": "请求体格式错误，期望设备数组"}), 400

    all_data = _load_all()
    all_data[user_id] = devices
    _save_all(all_data)
    return jsonify({"status": "ok", "count": len(devices)})


# ── 应用更新：本地存储 + 自定义信息 ──────────────────

@app.route("/api/update/info")
def get_update_info():
    """自定义更新信息（主源）。读取本地 data/update_info.json。

    无则 404，客户端回退 GitHub API。
    """
    data = _load_update_info()
    if data is None:
        return jsonify({"error": "暂无更新信息"}), 404
    return jsonify(data)


@app.route("/api/download/apk/<path:filename>")
def download_apk(filename: str):
    """流式服务本地 APK（send_file，支持 Range 续传，无需出站网络）。"""
    safe = secure_filename(filename)
    if not safe or safe != filename:
        return jsonify({"error": "非法文件名"}), 400
    apk_path = (APK_DIR / safe).resolve()
    # 路径穿越防护：确保解析后仍在 APK_DIR 内
    try:
        apk_path.relative_to(APK_DIR.resolve())
    except ValueError:
        return jsonify({"error": "非法路径"}), 400
    if not apk_path.is_file():
        return jsonify({"error": "文件不存在"}), 404
    return send_file(
        apk_path,
        as_attachment=True,
        download_name=safe,
        mimetype="application/vnd.android.package-archive",
    )


@app.route("/api/admin/upload-apk", methods=["POST"])
def admin_upload_apk():
    """上传 APK（X-Admin-Key 认证）。multipart 字段 apk。"""
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403
    if "apk" not in request.files:
        return jsonify({"error": "缺少 apk 文件字段"}), 400
    file = request.files["apk"]
    if not file.filename:
        return jsonify({"error": "文件名为空"}), 400
    filename = secure_filename(file.filename)
    if not filename.lower().endswith(".apk"):
        return jsonify({"error": "仅允许 .apk 文件"}), 400

    _ensure_apk_dir()
    target = APK_DIR / filename
    file.save(target)
    size = target.stat().st_size
    if size > MAX_APK_BYTES:
        target.unlink(missing_ok=True)
        return jsonify({"error": f"文件过大 {size} > {MAX_APK_BYTES}"}), 413
    return jsonify({"status": "ok", "filename": filename, "size": size})


@app.route("/api/admin/update-info", methods=["POST"])
def admin_update_info():
    """更新 update_info.json（X-Admin-Key 认证）。原子写。"""
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403
    try:
        payload = request.get_json(force=True)
    except Exception:
        return jsonify({"error": "JSON 解析失败"}), 400
    if not isinstance(payload, dict):
        return jsonify({"error": "期望 JSON 对象"}), 400
    _save_update_info(payload)
    return jsonify({"status": "ok", "data": payload})


# ── 应用更新代理 ──────────────────────────────────────

_GITHUB_RELEASE_URL = (
    "https://api.github.com/repos/hcei/WaterValve/releases/latest"
)
_CACHE_TTL_SECONDS = 300  # 5 分钟


def _fetch_github_release():
    """从 GitHub API 获取最新 release（带 5 分钟缓存）。"""
    resp = requests.get(
        _GITHUB_RELEASE_URL,
        headers={"Accept": "application/vnd.github.v3+json"},
        timeout=15,
    )
    resp.raise_for_status()
    return resp.json()


@lru_cache(maxsize=1)
def _cached_release():
    """缓存包装：返回 (data, timestamp) 元组。"""
    return _fetch_github_release(), time.time()


@app.route("/api/release/latest")
def proxy_latest_release():
    """GitHub Release 元数据代理（5 分钟缓存）。"""
    try:
        data, ts = _cached_release()
        if time.time() - ts > _CACHE_TTL_SECONDS:
            _cached_release.cache_clear()
            data, ts = _cached_release()
        return jsonify(data)
    except requests.RequestException as e:
        return jsonify({"error": f"GitHub API 不可用: {str(e)}"}), 502
    except Exception as e:
        return jsonify({"error": str(e)}), 500


@app.route("/api/release/apk")
def proxy_apk_download():
    """APK 下载代理（流式转发 GitHub Release asset）。

    tag 必须是 vX.Y.Z / X.Y.Z 格式（防 URL 注入）；
    filename 可选，覆盖默认 asset 名；默认按发布规范
    xiaohedida_v[版本号].apk（与客户端 Gitee 兜底源一致）。
    """
    tag = request.args.get("tag", "")
    if not re.fullmatch(r"v?\d+(\.\d+)*", tag or ""):
        return jsonify({"error": "tag 格式非法"}), 400

    filename = request.args.get("filename") or f"xiaohedida_v{tag.lstrip('vV')}.apk"
    # filename 仅允许字母数字与 . _ -，且必须以 .apk 结尾（防 URL 注入）
    if not re.fullmatch(r"[A-Za-z0-9._-]+\.apk", filename):
        return jsonify({"error": "filename 格式非法"}), 400

    github_url = (
        f"https://github.com/hcei/WaterValve/releases/download/"
        f"{tag}/{filename}"
    )

    try:
        resp = requests.get(github_url, stream=True, timeout=120)
        resp.raise_for_status()
    except requests.RequestException as e:
        return jsonify({"error": f"下载失败: {str(e)}"}), 502

    return Response(
        resp.iter_content(chunk_size=8192),
        content_type="application/vnd.android.package-archive",
        headers={
            "Content-Disposition": f"attachment; filename={filename}",
            "Content-Length": resp.headers.get("Content-Length", ""),
        },
    )


# ── 本地开发启动 ──────────────────────────────────────

if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8000"))
    print(f"河滴答 设备同步服务启动 → 端口 {port}")
    app.run(host="0.0.0.0", port=port, debug=False)
