"""
河滴答@一键开阀器 — 设备列表云端同步与管理服务 (PythonAnywhere 版)

Flask WSGI 应用，适配 PythonAnywhere 免费托管（Python 3.10+）。
使用内置 SQLite（WAL 模式）存储用户档案、设备列表、封禁状态与近 90 天用水事件，
启动时自动从既有 data/devices.json 与 data/banned.json 幂等迁移（保留原 JSON 备份）。

API:
    GET  /              → 健康检查
    GET  /api/health    → 健康检查
    GET  /api/devices/{userId}   → 获取设备列表（响应头 X-Sync-Initialized 标识是否上云过）
    POST /api/devices/{userId}   → 全量替换设备列表
    POST /api/usage/{userId}     → 上报一次 App 内原生开阀用水事件

    GET  /admin                  → 可视化管理控制台
    POST /api/admin/login        → 管理端登录（Session Cookie）
    POST /api/admin/logout       → 管理端退出
    GET  /api/admin/me           → 当前管理端会话状态
    GET  /api/admin/overview     → 概览统计
    GET  /api/admin/users        → 用户列表（搜索/筛选/排序/近7天用水）
    GET  /api/admin/users/{id}   → 用户设备与近7天用水明细
    POST /api/admin/users/{id}/ban             → 封禁/解封用户
    DELETE /api/admin/users/{id}/devices       → 清空用户设备
    DELETE /api/admin/users/{id}/devices/{did} → 删除用户单个设备

    GET  /api/update/info              → 自定义更新信息（主源）
    GET  /api/download/apk/<filename>  → 本地 APK 流式下载
    POST /api/admin/upload-apk         → 上传 APK（Session 或 X-Admin-Key 认证）
    POST /api/admin/update-info        → 更新 update_info.json（Session 或 X-Admin-Key 认证）

    GET  /api/release/latest  → GitHub Release 元数据代理（回退）
    GET  /api/release/apk     → GitHub Release APK 流式代理（回退）
"""

import hashlib
import json
import os
import re
import secrets
import sqlite3
import threading
import time
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import requests
from flask import Flask, Response, jsonify, render_template, request, send_file, session, stream_with_context
from werkzeug.utils import secure_filename

# ── 配置 ──────────────────────────────────────────────

BASE_DIR = Path(__file__).resolve().parent


def _load_dotenv() -> None:
    """优先从同目录 .env 文件读取环境变量（PythonAnywhere 免费版无环境变量界面）。"""
    env_file = BASE_DIR / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and "=" in line and not line.startswith("#"):
                k, v = line.split("=", 1)
                os.environ.setdefault(k.strip(), v.strip())


_load_dotenv()

DATA_DIR = Path(os.environ.get("WATERVALVE_DATA_DIR") or (BASE_DIR / "data"))
DATA_FILE = DATA_DIR / "devices.json"
BANNED_FILE = DATA_DIR / "banned.json"
DB_FILE = DATA_DIR / "watervalve.db"

# 应用更新：本地 APK 存储 + 自定义更新信息
APK_DIR = DATA_DIR / "apks"
UPDATE_INFO_FILE = DATA_DIR / "update_info.json"
ADMIN_KEY = os.environ.get("UPDATE_ADMIN_KEY", "")
MAX_APK_BYTES = 80 * 1024 * 1024  # 80MB 上限，防误传大文件
MAX_REQUEST_CONTENT_BYTES = 82 * 1024 * 1024  # 留出 multipart 表单头余量
MAX_DEVICES_BODY_BYTES = 128 * 1024  # 单次设备同步请求体上限 128KB
MAX_DEVICES_COUNT = 100  # 单用户设备数量上限
ADMIN_LOGIN_WINDOW_SECONDS = 300
ADMIN_LOGIN_MAX_FAILURES = 10

# 设备同步接口共享密钥（与客户端 Constants.SYNC_AUTH_TOKEN 同值）。
# 灰度策略：未配置（空串）时接口不校验；正式配置后需携带 X-App-Token。
SYNC_AUTH_TOKEN = os.environ.get("SYNC_AUTH_TOKEN", "")

USAGE_RETENTION_SECONDS = 90 * 86400
SEVEN_DAYS_SECONDS = 7 * 86400
READ_ACTIVITY_THROTTLE_SECONDS = 300.0
USAGE_PRUNE_INTERVAL_SECONDS = 3600.0
CN_TZ = timezone(timedelta(hours=8))
DEFAULT_BAN_REASON = "您的账号因违规行为已被管理员封禁"

app = Flask(__name__, template_folder=str(BASE_DIR / "templates"))
app.config["MAX_CONTENT_LENGTH"] = MAX_REQUEST_CONTENT_BYTES


def _should_use_secure_cookie() -> bool:
    raw = os.environ.get("SESSION_COOKIE_SECURE", "").strip().lower()
    if raw in ("0", "false", "no"):
        return False
    if raw in ("1", "true", "yes"):
        return True
    return not bool(app.config.get("TESTING", False))


def _configure_app_secret() -> None:
    env_secret = os.environ.get("ADMIN_SESSION_SECRET", "").strip()
    if env_secret:
        app.secret_key = env_secret
    elif ADMIN_KEY:
        app.secret_key = hashlib.sha256(
            f"{ADMIN_KEY}:watervalve-admin-session-v1".encode("utf-8")
        ).hexdigest()
    else:
        app.secret_key = secrets.token_hex(32)


_configure_app_secret()
app.config.update(
    SESSION_COOKIE_HTTPONLY=True,
    SESSION_COOKIE_SAMESITE="Lax",
    SESSION_COOKIE_SECURE=_should_use_secure_cookie(),
    PERMANENT_SESSION_LIFETIME=timedelta(hours=24),
)

_DB_INIT_LOCK = threading.Lock()
_DB_INITIALIZED_PATH: Path | None = None
_LOGIN_RATE_LOCK = threading.Lock()
_LOGIN_FAIL_BUCKETS: dict[str, list[float]] = {}
_USAGE_PRUNE_LOCK = threading.Lock()
_LAST_USAGE_PRUNE_AT: float = 0.0
_RELEASE_CACHE_LOCK = threading.Lock()
_RELEASE_CACHE: tuple[Any, float] | None = None


def reload_config_from_env() -> None:
    """供测试环境或运行时刷新目录与密钥配置。"""
    global DATA_DIR, DATA_FILE, BANNED_FILE, DB_FILE, APK_DIR, UPDATE_INFO_FILE
    global ADMIN_KEY, SYNC_AUTH_TOKEN, _DB_INITIALIZED_PATH, _LAST_USAGE_PRUNE_AT, _RELEASE_CACHE
    _load_dotenv()
    DATA_DIR = Path(os.environ.get("WATERVALVE_DATA_DIR") or (BASE_DIR / "data"))
    DATA_FILE = DATA_DIR / "devices.json"
    BANNED_FILE = DATA_DIR / "banned.json"
    DB_FILE = DATA_DIR / "watervalve.db"
    APK_DIR = DATA_DIR / "apks"
    UPDATE_INFO_FILE = DATA_DIR / "update_info.json"
    ADMIN_KEY = os.environ.get("UPDATE_ADMIN_KEY", "")
    SYNC_AUTH_TOKEN = os.environ.get("SYNC_AUTH_TOKEN", "")
    _DB_INITIALIZED_PATH = None
    _configure_app_secret()
    app.config["SESSION_COOKIE_SECURE"] = _should_use_secure_cookie()
    with _LOGIN_RATE_LOCK:
        _LOGIN_FAIL_BUCKETS.clear()
    with _USAGE_PRUNE_LOCK:
        _LAST_USAGE_PRUNE_AT = 0.0
    with _RELEASE_CACHE_LOCK:
        _RELEASE_CACHE = None


# ── 数据库与迁移层 ────────────────────────────────────────


def _ensure_data_dir() -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)


@contextmanager
def _open_connection(enable_wal: bool = False):
    _ensure_data_dir()
    conn = sqlite3.connect(str(DB_FILE), timeout=15.0)
    conn.row_factory = sqlite3.Row
    try:
        conn.execute("PRAGMA busy_timeout=15000")
        if enable_wal:
            try:
                conn.execute("PRAGMA journal_mode=WAL")
            except sqlite3.OperationalError:
                pass
        conn.execute("PRAGMA synchronous=NORMAL")
        conn.execute("PRAGMA foreign_keys=ON")
        yield conn
    finally:
        conn.close()


def _parse_banned_json(raw: Any) -> list[tuple[str, str]]:
    """兼容 {"banned": [...]} 或直接列表；支持字符串 userId 或 {userId, reason}。"""
    entries = raw.get("banned", []) if isinstance(raw, dict) else (raw if isinstance(raw, list) else [])
    result: list[tuple[str, str]] = []
    for item in entries:
        if isinstance(item, str) and item.strip():
            result.append((item.strip(), ""))
        elif isinstance(item, dict):
            uid = str(item.get("userId") or item.get("user_id") or "").strip()
            reason = str(item.get("reason") or "").strip()
            if uid:
                result.append((uid, reason))
    return result


def _ensure_db_ready() -> None:
    global _DB_INITIALIZED_PATH
    if _DB_INITIALIZED_PATH == DB_FILE and DB_FILE.exists():
        return
    with _DB_INIT_LOCK:
        if _DB_INITIALIZED_PATH == DB_FILE and DB_FILE.exists():
            return
        with _open_connection(enable_wal=True) as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS meta (
                    k TEXT PRIMARY KEY,
                    v TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS users (
                    user_id TEXT PRIMARY KEY,
                    student_id TEXT NOT NULL DEFAULT '',
                    is_banned INTEGER NOT NULL DEFAULT 0,
                    ban_reason TEXT NOT NULL DEFAULT '',
                    banned_at REAL,
                    devices_initialized INTEGER NOT NULL DEFAULT 0,
                    created_at REAL NOT NULL,
                    last_active_at REAL NOT NULL,
                    updated_at REAL NOT NULL
                );
                CREATE TABLE IF NOT EXISTS user_devices (
                    user_id TEXT PRIMARY KEY,
                    devices_json TEXT NOT NULL,
                    device_count INTEGER NOT NULL DEFAULT 0,
                    updated_at REAL NOT NULL,
                    FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
                );
                CREATE TABLE IF NOT EXISTS water_usage_events (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id TEXT NOT NULL,
                    device_id TEXT NOT NULL DEFAULT '',
                    device_name TEXT NOT NULL DEFAULT '',
                    created_at REAL NOT NULL
                );
                CREATE INDEX IF NOT EXISTS idx_usage_user_time
                    ON water_usage_events(user_id, created_at);
                CREATE INDEX IF NOT EXISTS idx_usage_time
                    ON water_usage_events(created_at);
                CREATE INDEX IF NOT EXISTS idx_users_student_id
                    ON users(student_id);
                """
            )

            migrated = conn.execute(
                "SELECT v FROM meta WHERE k = 'legacy_json_migrated'"
            ).fetchone()
            user_count_row = conn.execute("SELECT COUNT(*) AS cnt FROM users").fetchone()
            user_count = int(user_count_row["cnt"]) if user_count_row else 0

            if migrated is None and user_count == 0:
                now = time.time()
                if DATA_FILE.exists():
                    try:
                        legacy_devices = json.loads(DATA_FILE.read_text(encoding="utf-8"))
                    except (json.JSONDecodeError, OSError):
                        legacy_devices = {}
                    if isinstance(legacy_devices, dict):
                        for uid, dev_list in legacy_devices.items():
                            uid_str = str(uid).strip()
                            if not uid_str:
                                continue
                            clean_list = dev_list if isinstance(dev_list, list) else []
                            conn.execute(
                                """
                                INSERT OR IGNORE INTO users(
                                    user_id, student_id, is_banned, ban_reason, banned_at,
                                    devices_initialized, created_at, last_active_at, updated_at
                                ) VALUES (?, '', 0, '', NULL, 1, ?, ?, ?)
                                """,
                                (uid_str, now, now, now),
                            )
                            conn.execute(
                                """
                                INSERT OR REPLACE INTO user_devices(
                                    user_id, devices_json, device_count, updated_at
                                ) VALUES (?, ?, ?, ?)
                                """,
                                (
                                    uid_str,
                                    json.dumps(clean_list, ensure_ascii=False),
                                    len(clean_list),
                                    now,
                                ),
                            )

                if BANNED_FILE.exists():
                    try:
                        legacy_banned = json.loads(BANNED_FILE.read_text(encoding="utf-8"))
                    except (json.JSONDecodeError, OSError):
                        legacy_banned = {}
                    for uid_str, reason in _parse_banned_json(legacy_banned):
                        conn.execute(
                            """
                            INSERT INTO users(
                                user_id, student_id, is_banned, ban_reason, banned_at,
                                devices_initialized, created_at, last_active_at, updated_at
                            ) VALUES (?, '', 1, ?, ?, 0, ?, ?, ?)
                            ON CONFLICT(user_id) DO UPDATE SET
                                is_banned = 1,
                                ban_reason = CASE WHEN excluded.ban_reason != '' THEN excluded.ban_reason ELSE users.ban_reason END,
                                banned_at = COALESCE(users.banned_at, excluded.banned_at),
                                updated_at = excluded.updated_at
                            """,
                            (uid_str, reason, now, now, now, now),
                        )

                conn.execute(
                    "INSERT OR REPLACE INTO meta(k, v) VALUES ('legacy_json_migrated', ?)",
                    (str(now),),
                )
            conn.commit()
        _DB_INITIALIZED_PATH = DB_FILE


def _get_db():
    _ensure_db_ready()
    return _open_connection()


def _extract_student_id() -> str:
    return (request.headers.get("X-Student-Id") or "").strip()[:64]


def _upsert_user_activity(
    conn: sqlite3.Connection,
    user_id: str,
    student_id: str,
    now: float,
    *,
    read_only_throttle_sec: float = 0.0,
) -> sqlite3.Row:
    existing = conn.execute(
        "SELECT * FROM users WHERE user_id = ?", (user_id,)
    ).fetchone()
    if existing is None:
        conn.execute(
            """
            INSERT INTO users(
                user_id, student_id, is_banned, ban_reason, banned_at,
                devices_initialized, created_at, last_active_at, updated_at
            ) VALUES (?, ?, 0, '', NULL, 0, ?, ?, ?)
            """,
            (user_id, student_id, now, now, now),
        )
        return conn.execute(
            "SELECT * FROM users WHERE user_id = ?", (user_id,)
        ).fetchone()

    new_student_id = student_id if student_id else existing["student_id"]
    if (
        read_only_throttle_sec > 0.0
        and new_student_id == existing["student_id"]
        and (now - float(existing["last_active_at"] or 0.0)) < read_only_throttle_sec
    ):
        return existing

    conn.execute(
        """
        UPDATE users
        SET student_id = ?, last_active_at = ?, updated_at = ?
        WHERE user_id = ?
        """,
        (new_student_id, now, now, user_id),
    )
    return conn.execute(
        "SELECT * FROM users WHERE user_id = ?", (user_id,)
    ).fetchone()


def _banned_response(user_row: sqlite3.Row):
    reason = (user_row["ban_reason"] or "").strip() or DEFAULT_BAN_REASON
    return jsonify({"error": "banned", "reason": reason}), 403


# ── 鉴权 ──────────────────────────────────────────────


@app.before_request
def check_sync_auth():
    """设备同步与用水上报鉴权：/api/devices/*、/api/usage/*、/api/account/* 校验 X-App-Token。"""
    if request.method == "OPTIONS":
        return None
    if not SYNC_AUTH_TOKEN:
        return None  # 灰度期：服务器未配置密钥，直接放行
    if (
        request.path.startswith("/api/devices/")
        or request.path.startswith("/api/usage/")
        or request.path.startswith("/api/account/")
    ):
        token = request.headers.get("X-App-Token") or ""
        if not secrets.compare_digest(token, SYNC_AUTH_TOKEN):
            return jsonify({"error": "unauthorized"}), 401
    return None


def _is_valid_admin_key(candidate: str) -> bool:
    if not ADMIN_KEY or not candidate:
        return False
    return secrets.compare_digest(candidate, ADMIN_KEY)


def _is_same_origin_browser_request() -> bool:
    """对基于 Session Cookie 的管理端写请求校验同源 Origin / Referer，防御 CSRF。"""
    expected_host = (request.host or "").strip().lower()
    if not expected_host:
        return False
    origin = (request.headers.get("Origin") or "").strip()
    if origin:
        return urlparse(origin).netloc.lower() == expected_host
    referer = (request.headers.get("Referer") or "").strip()
    if referer:
        return urlparse(referer).netloc.lower() == expected_host
    return False


def _client_ip() -> str:
    forwarded = (request.headers.get("X-Forwarded-For") or "").split(",")[0].strip()
    return forwarded or (request.remote_addr or "unknown")


def _check_login_rate_limit(ip: str) -> int:
    now = time.time()
    cutoff = now - ADMIN_LOGIN_WINDOW_SECONDS
    with _LOGIN_RATE_LOCK:
        attempts = [ts for ts in _LOGIN_FAIL_BUCKETS.get(ip, []) if ts > cutoff]
        if attempts:
            _LOGIN_FAIL_BUCKETS[ip] = attempts
        else:
            _LOGIN_FAIL_BUCKETS.pop(ip, None)
        if len(attempts) >= ADMIN_LOGIN_MAX_FAILURES:
            retry_after = max(1, int(attempts[0] + ADMIN_LOGIN_WINDOW_SECONDS - now))
            return retry_after
    return 0


def _record_login_failure(ip: str) -> None:
    now = time.time()
    cutoff = now - ADMIN_LOGIN_WINDOW_SECONDS
    with _LOGIN_RATE_LOCK:
        attempts = [ts for ts in _LOGIN_FAIL_BUCKETS.get(ip, []) if ts > cutoff]
        attempts.append(now)
        _LOGIN_FAIL_BUCKETS[ip] = attempts


def _clear_login_failures(ip: str) -> None:
    with _LOGIN_RATE_LOCK:
        _LOGIN_FAIL_BUCKETS.pop(ip, None)


def _check_admin() -> tuple[bool, str]:
    """校验管理权限：支持已登录 Session Cookie（写请求须同源）或请求头 X-Admin-Key。"""
    if not ADMIN_KEY:
        return False, "管理接口未配置 UPDATE_ADMIN_KEY"
    key = request.headers.get("X-Admin-Key", "")
    if _is_valid_admin_key(key):
        return True, ""
    if session.get("admin_ok") is True:
        if request.method in ("POST", "DELETE", "PUT", "PATCH") and not _is_same_origin_browser_request():
            return False, "跨源管理写请求被拒绝"
        return True, ""
    return False, "未登录或管理密钥无效"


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


# ── CORS 支持（仅对客户端公开 API 开放，严禁覆盖管理端） ───


_PUBLIC_CORS_PREFIXES = (
    "/api/devices/",
    "/api/usage/",
    "/api/account/",
    "/api/update/",
    "/api/download/",
    "/api/release/",
    "/api/health",
)


@app.after_request
def add_cors(response):
    if request.path == "/" or request.path.startswith(_PUBLIC_CORS_PREFIXES):
        response.headers["Access-Control-Allow-Origin"] = "*"
        response.headers["Access-Control-Allow-Methods"] = "GET, POST, OPTIONS"
        response.headers["Access-Control-Allow-Headers"] = (
            "Content-Type, X-App-Token, X-Student-Id"
        )
        response.headers["Access-Control-Expose-Headers"] = "X-Sync-Initialized"
    return response


# ── 健康检查与设备同步 API ─────────────────────────────


@app.route("/", defaults={"path": ""}, methods=["OPTIONS"])
@app.route("/<path:path>", methods=["OPTIONS"])
def handle_options(path):
    return "", 204


@app.route("/")
@app.route("/api/health")
def health():
    _ensure_db_ready()
    return jsonify({"status": "ok", "service": "device-sync", "storage": "sqlite"})


@app.route("/api/devices/<user_id>", methods=["GET"])
def get_devices(user_id: str):
    uid = user_id.strip()
    if not uid:
        return jsonify({"error": "userId 不能为空"}), 400

    student_id = _extract_student_id()
    now = time.time()
    with _get_db() as conn:
        user_row = _upsert_user_activity(
            conn,
            uid,
            student_id,
            now,
            read_only_throttle_sec=READ_ACTIVITY_THROTTLE_SECONDS,
        )
        if int(user_row["is_banned"]) == 1:
            if conn.in_transaction:
                conn.commit()
            return _banned_response(user_row)

        dev_row = conn.execute(
            "SELECT devices_json FROM user_devices WHERE user_id = ?", (uid,)
        ).fetchone()
        initialized = bool(int(user_row["devices_initialized"]))
        devices: list[dict[str, Any]] = []
        if dev_row is not None:
            try:
                parsed = json.loads(dev_row["devices_json"])
                if isinstance(parsed, list):
                    devices = parsed
            except json.JSONDecodeError:
                devices = []
        if conn.in_transaction:
            conn.commit()

    resp = jsonify(devices)
    resp.headers["X-Sync-Initialized"] = "true" if initialized else "false"
    return resp


def _sanitize_devices_list(raw_devices: list[Any]) -> list[dict[str, Any]]:
    """白名单清洗客户端上传设备数组，防止任意巨型键或无效条目撑爆 SQLite。"""
    sanitized: list[dict[str, Any]] = []
    for item in raw_devices:
        if not isinstance(item, dict):
            continue
        dev_id = str(item.get("id") or "").strip()[:128]
        if not dev_id:
            continue
        sanitized.append(
            {
                "id": dev_id,
                "qrContent": str(item.get("qrContent") or "").strip()[:1024],
                "name": str(item.get("name") or "").strip()[:128],
                "customName": str(item.get("customName") or "").strip()[:128],
                "macAddress": str(item.get("macAddress") or "").strip()[:64],
                "rssi": int(item["rssi"]) if isinstance(item.get("rssi"), (int, float)) else 0,
                "displayOrder": (
                    int(item["displayOrder"])
                    if isinstance(item.get("displayOrder"), (int, float))
                    else 0
                ),
                "isFavorite": bool(item.get("isFavorite", False)),
                "lastUsedAt": (
                    int(item["lastUsedAt"])
                    if isinstance(item.get("lastUsedAt"), (int, float))
                    else 0
                ),
                "userId": str(item.get("userId") or "").strip()[:128],
            }
        )
    return sanitized


@app.route("/api/devices/<user_id>", methods=["POST"])
def save_devices(user_id: str):
    uid = user_id.strip()
    if not uid:
        return jsonify({"error": "userId 不能为空"}), 400

    raw_body = request.get_data(cache=True)
    if len(raw_body) > MAX_DEVICES_BODY_BYTES:
        return jsonify({"error": "请求体超过 128KB 上限"}), 413

    try:
        payload = request.get_json(force=True)
    except Exception:
        return jsonify({"error": "JSON 解析失败"}), 400

    if isinstance(payload, list):
        raw_devices = payload
    elif isinstance(payload, dict) and isinstance(payload.get("devices"), list):
        raw_devices = payload["devices"]
    else:
        return jsonify({"error": "请求体格式错误，期望设备数组"}), 400

    if len(raw_devices) > MAX_DEVICES_COUNT:
        return jsonify({"error": f"设备数量超过上限 ({MAX_DEVICES_COUNT})"}), 400

    devices = _sanitize_devices_list(raw_devices)

    student_id = _extract_student_id()
    now = time.time()
    with _get_db() as conn:
        user_row = _upsert_user_activity(conn, uid, student_id, now)
        if int(user_row["is_banned"]) == 1:
            conn.commit()
            return _banned_response(user_row)

        conn.execute(
            "UPDATE users SET devices_initialized = 1, updated_at = ? WHERE user_id = ?",
            (now, uid),
        )
        conn.execute(
            """
            INSERT OR REPLACE INTO user_devices(user_id, devices_json, device_count, updated_at)
            VALUES (?, ?, ?, ?)
            """,
            (uid, json.dumps(devices, ensure_ascii=False), len(devices), now),
        )
        conn.commit()

    return jsonify({"status": "ok", "count": len(devices)})


@app.route("/api/usage/<user_id>", methods=["POST"])
def report_usage(user_id: str):
    """记录一次 App 内原生开阀页成功开阀事件，并惰性清理超过 90 天的旧记录。"""
    uid = user_id.strip()
    if not uid:
        return jsonify({"error": "userId 不能为空"}), 400

    payload = request.get_json(silent=True) or {}
    if not isinstance(payload, dict):
        payload = {}
    device_id = str(payload.get("deviceId") or "").strip()[:128]
    device_name = str(payload.get("deviceName") or "").strip()[:128]

    student_id = _extract_student_id()
    now = time.time()
    cutoff_90d = now - USAGE_RETENTION_SECONDS

    with _get_db() as conn:
        user_row = _upsert_user_activity(conn, uid, student_id, now)
        if int(user_row["is_banned"]) == 1:
            conn.commit()
            return _banned_response(user_row)

        conn.execute(
            """
            INSERT INTO water_usage_events(user_id, device_id, device_name, created_at)
            VALUES (?, ?, ?, ?)
            """,
            (uid, device_id, device_name, now),
        )
        global _LAST_USAGE_PRUNE_AT
        should_prune = False
        with _USAGE_PRUNE_LOCK:
            if now - _LAST_USAGE_PRUNE_AT >= USAGE_PRUNE_INTERVAL_SECONDS:
                _LAST_USAGE_PRUNE_AT = now
                should_prune = True
        if should_prune:
            conn.execute(
                "DELETE FROM water_usage_events WHERE created_at < ?",
                (cutoff_90d,),
            )
        conn.commit()

    return jsonify({"status": "ok"})


@app.route("/api/account/<user_id>/status", methods=["GET"])
def get_account_status(user_id: str):
    """实时核验账号状态与上报学号：封禁返回 403，正常返回 200。"""
    uid = user_id.strip()
    if not uid:
        return jsonify({"error": "userId 不能为空"}), 400

    student_id = _extract_student_id()
    now = time.time()
    with _get_db() as conn:
        user_row = _upsert_user_activity(
            conn,
            uid,
            student_id,
            now,
            read_only_throttle_sec=READ_ACTIVITY_THROTTLE_SECONDS,
        )
        if conn.in_transaction:
            conn.commit()
        if int(user_row["is_banned"]) == 1:
            return _banned_response(user_row)

    return jsonify({"banned": False, "userId": uid})


# ── 可视化管理控制台与管理 API ──────────────────────────


@app.route("/admin")
def admin_page():
    return render_template("admin.html", admin_configured=bool(ADMIN_KEY))


@app.route("/api/admin/me", methods=["GET"])
def admin_me():
    return jsonify(
        {
            "authenticated": session.get("admin_ok") is True,
            "configured": bool(ADMIN_KEY),
        }
    )


@app.route("/api/admin/login", methods=["POST"])
def admin_login():
    if not ADMIN_KEY:
        return jsonify({"error": "服务端尚未配置 UPDATE_ADMIN_KEY"}), 503
    if not _is_same_origin_browser_request():
        return jsonify({"error": "跨源登录请求被拒绝"}), 403
    ip = _client_ip()
    retry_after = _check_login_rate_limit(ip)
    if retry_after > 0:
        resp = jsonify({"error": "失败次数过多，请稍后再试"})
        resp.headers["Retry-After"] = str(retry_after)
        return resp, 429

    payload = request.get_json(silent=True) or {}
    key = str(payload.get("key") or "")
    if not _is_valid_admin_key(key):
        _record_login_failure(ip)
        return jsonify({"error": "管理员密钥错误"}), 403
    _clear_login_failures(ip)
    session.permanent = True
    session["admin_ok"] = True
    return jsonify({"status": "ok"})


@app.route("/api/admin/logout", methods=["POST"])
def admin_logout():
    if session.get("admin_ok") is True and not _is_same_origin_browser_request():
        return jsonify({"error": "跨源请求被拒绝"}), 403
    session.clear()
    return jsonify({"status": "ok"})


@app.route("/api/admin/overview", methods=["GET"])
def admin_overview():
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403

    since_7d = time.time() - SEVEN_DAYS_SECONDS
    with _get_db() as conn:
        users_stat = conn.execute(
            """
            SELECT
                COUNT(*) AS total_users,
                COALESCE(SUM(CASE WHEN is_banned = 1 THEN 1 ELSE 0 END), 0) AS banned_users
            FROM users
            """
        ).fetchone()
        devices_stat = conn.execute(
            "SELECT COALESCE(SUM(device_count), 0) AS total_devices FROM user_devices"
        ).fetchone()
        usage_7d_row = conn.execute(
            "SELECT COUNT(*) AS cnt FROM water_usage_events WHERE created_at >= ?",
            (since_7d,),
        ).fetchone()
        usage_total_row = conn.execute(
            "SELECT COUNT(*) AS cnt FROM water_usage_events"
        ).fetchone()

    total_users = int(users_stat["total_users"])
    banned_users = int(users_stat["banned_users"])
    return jsonify(
        {
            "totalUsers": total_users,
            "activeUsers": total_users - banned_users,
            "bannedUsers": banned_users,
            "totalDevices": int(devices_stat["total_devices"]),
            "usageLast7d": int(usage_7d_row["cnt"]),
            "totalUsageEvents": int(usage_total_row["cnt"]),
        }
    )


def _escape_like(term: str) -> str:
    return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


@app.route("/api/admin/users", methods=["GET"])
def admin_users():
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403

    q = (request.args.get("q") or "").strip().lower()
    status = (request.args.get("status") or "all").strip().lower()
    sort_by = (request.args.get("sort") or "last_active").strip().lower()
    limit_raw = request.args.get("limit", type=int)
    offset_raw = request.args.get("offset", type=int) or 0
    since_7d = time.time() - SEVEN_DAYS_SECONDS

    order_clauses = {
        "usage_7d": "usage_7d DESC, u.last_active_at DESC",
        "device_count": "device_count DESC, u.last_active_at DESC",
        "last_active": "u.last_active_at DESC",
        "student_id": "CASE WHEN u.student_id = '' THEN 1 ELSE 0 END ASC, u.student_id ASC, u.user_id ASC",
    }
    order_sql = order_clauses.get(sort_by, order_clauses["last_active"])

    where_parts = []
    params: list[Any] = [since_7d]
    if status == "active":
        where_parts.append("u.is_banned = 0")
    elif status == "banned":
        where_parts.append("u.is_banned = 1")

    if q:
        where_parts.append(
            "(LOWER(u.student_id) LIKE ? ESCAPE '\\' OR LOWER(u.user_id) LIKE ? ESCAPE '\\')"
        )
        like_q = f"%{_escape_like(q)}%"
        params.extend([like_q, like_q])

    where_sql = f"WHERE {' AND '.join(where_parts)}" if where_parts else ""
    limit_sql = ""
    if limit_raw is not None and limit_raw > 0:
        safe_limit = min(limit_raw, 500)
        safe_offset = max(offset_raw, 0)
        limit_sql = "LIMIT ? OFFSET ?"
        params.extend([safe_limit, safe_offset])

    sql = f"""
        SELECT
            u.user_id,
            u.student_id,
            u.is_banned,
            u.ban_reason,
            u.banned_at,
            u.devices_initialized,
            u.created_at,
            u.last_active_at,
            u.updated_at,
            COALESCE(d.device_count, 0) AS device_count,
            COALESCE(w.usage_7d, 0) AS usage_7d
        FROM users u
        LEFT JOIN user_devices d ON d.user_id = u.user_id
        LEFT JOIN (
            SELECT user_id, COUNT(*) AS usage_7d
            FROM water_usage_events
            WHERE created_at >= ?
            GROUP BY user_id
        ) w ON w.user_id = u.user_id
        {where_sql}
        ORDER BY {order_sql}
        {limit_sql}
    """

    with _get_db() as conn:
        rows = conn.execute(sql, params).fetchall()

    users_payload = [
        {
            "userId": r["user_id"],
            "studentId": r["student_id"],
            "deviceCount": int(r["device_count"]),
            "isBanned": bool(int(r["is_banned"])),
            "banReason": r["ban_reason"],
            "bannedAt": r["banned_at"],
            "devicesInitialized": bool(int(r["devices_initialized"])),
            "usage7d": int(r["usage_7d"]),
            "createdAt": r["created_at"],
            "lastActiveAt": r["last_active_at"],
            "updatedAt": r["updated_at"],
        }
        for r in rows
    ]
    return jsonify({"users": users_payload, "total": len(users_payload)})


@app.route("/api/admin/users/<user_id>", methods=["GET"])
def admin_user_detail(user_id: str):
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403

    uid = user_id.strip()
    since_7d = time.time() - SEVEN_DAYS_SECONDS
    today_cn = datetime.now(CN_TZ).date()
    start_day_cn = today_cn - timedelta(days=6)
    start_ts_7d_cn = datetime(
        start_day_cn.year, start_day_cn.month, start_day_cn.day, tzinfo=CN_TZ
    ).timestamp()

    with _get_db() as conn:
        user_row = conn.execute(
            "SELECT * FROM users WHERE user_id = ?", (uid,)
        ).fetchone()
        if user_row is None:
            return jsonify({"error": "用户不存在"}), 404

        dev_row = conn.execute(
            "SELECT devices_json FROM user_devices WHERE user_id = ?", (uid,)
        ).fetchone()
        devices: list[dict[str, Any]] = []
        if dev_row is not None:
            try:
                parsed = json.loads(dev_row["devices_json"])
                if isinstance(parsed, list):
                    devices = parsed
            except json.JSONDecodeError:
                devices = []

        usage_rows = conn.execute(
            """
            SELECT id, device_id, device_name, created_at
            FROM water_usage_events
            WHERE user_id = ? AND created_at >= ?
            ORDER BY created_at DESC
            LIMIT 50
            """,
            (uid, since_7d),
        ).fetchall()

        total_7d_row = conn.execute(
            """
            SELECT COUNT(*) AS cnt
            FROM water_usage_events
            WHERE user_id = ? AND created_at >= ?
            """,
            (uid, since_7d),
        ).fetchone()

        daily_rows = conn.execute(
            """
            SELECT date(created_at + 28800, 'unixepoch') AS day_key, COUNT(*) AS cnt
            FROM water_usage_events
            WHERE user_id = ? AND created_at >= ?
            GROUP BY day_key
            """,
            (uid, start_ts_7d_cn),
        ).fetchall()

    daily_map: dict[str, int] = {}
    for offset in range(6, -1, -1):
        daily_map[(today_cn - timedelta(days=offset)).isoformat()] = 0
    for row in daily_rows:
        day_key = row["day_key"]
        if day_key in daily_map:
            daily_map[day_key] = int(row["cnt"])

    return jsonify(
        {
            "user": {
                "userId": user_row["user_id"],
                "studentId": user_row["student_id"],
                "isBanned": bool(int(user_row["is_banned"])),
                "banReason": user_row["ban_reason"],
                "bannedAt": user_row["banned_at"],
                "devicesInitialized": bool(int(user_row["devices_initialized"])),
                "deviceCount": len(devices),
                "usage7d": int(total_7d_row["cnt"]),
                "createdAt": user_row["created_at"],
                "lastActiveAt": user_row["last_active_at"],
                "updatedAt": user_row["updated_at"],
            },
            "devices": devices,
            "dailyUsage7d": [
                {"date": day, "count": cnt} for day, cnt in daily_map.items()
            ],
            "recentUsage": [
                {
                    "id": int(r["id"]),
                    "deviceId": r["device_id"],
                    "deviceName": r["device_name"] or "未命名设备",
                    "createdAt": r["created_at"],
                }
                for r in usage_rows
            ],
        }
    )


@app.route("/api/admin/users/<user_id>/ban", methods=["POST"])
def admin_ban_user(user_id: str):
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403

    uid = user_id.strip()
    payload = request.get_json(silent=True) or {}
    if not isinstance(payload, dict) or "banned" not in payload:
        return jsonify({"error": "请求体缺少 banned 字段"}), 400

    banned = bool(payload["banned"])
    reason = str(payload.get("reason") or "").strip()[:200]
    now = time.time()

    with _get_db() as conn:
        user_row = conn.execute(
            "SELECT user_id FROM users WHERE user_id = ?", (uid,)
        ).fetchone()
        if user_row is None:
            return jsonify({"error": "用户不存在"}), 404

        if banned:
            conn.execute(
                """
                UPDATE users
                SET is_banned = 1, ban_reason = ?, banned_at = ?, updated_at = ?
                WHERE user_id = ?
                """,
                (reason, now, now, uid),
            )
        else:
            conn.execute(
                """
                UPDATE users
                SET is_banned = 0, ban_reason = '', banned_at = NULL, updated_at = ?
                WHERE user_id = ?
                """,
                (now, uid),
            )
        conn.commit()

    return jsonify({"status": "ok", "userId": uid, "isBanned": banned, "banReason": reason if banned else ""})


@app.route("/api/admin/users/<user_id>/devices", methods=["DELETE"])
def admin_clear_user_devices(user_id: str):
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403

    uid = user_id.strip()
    now = time.time()
    with _get_db() as conn:
        user_row = conn.execute(
            "SELECT user_id FROM users WHERE user_id = ?", (uid,)
        ).fetchone()
        if user_row is None:
            return jsonify({"error": "用户不存在"}), 404

        conn.execute(
            "UPDATE users SET devices_initialized = 1, updated_at = ? WHERE user_id = ?",
            (now, uid),
        )
        conn.execute(
            """
            INSERT OR REPLACE INTO user_devices(user_id, devices_json, device_count, updated_at)
            VALUES (?, '[]', 0, ?)
            """,
            (uid, now),
        )
        conn.commit()

    return jsonify({"status": "ok", "count": 0})


@app.route("/api/admin/users/<user_id>/devices/<device_id>", methods=["DELETE"])
def admin_delete_user_device(user_id: str, device_id: str):
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403

    uid = user_id.strip()
    did = device_id.strip()
    now = time.time()
    with _get_db() as conn:
        user_row = conn.execute(
            "SELECT user_id FROM users WHERE user_id = ?", (uid,)
        ).fetchone()
        if user_row is None:
            return jsonify({"error": "用户不存在"}), 404

        dev_row = conn.execute(
            "SELECT devices_json FROM user_devices WHERE user_id = ?", (uid,)
        ).fetchone()
        devices: list[dict[str, Any]] = []
        if dev_row is not None:
            try:
                parsed = json.loads(dev_row["devices_json"])
                if isinstance(parsed, list):
                    devices = parsed
            except json.JSONDecodeError:
                devices = []

        remaining = [d for d in devices if str(d.get("id") or "") != did]
        if len(remaining) == len(devices):
            return jsonify({"error": "设备不存在"}), 404

        conn.execute(
            "UPDATE users SET devices_initialized = 1, updated_at = ? WHERE user_id = ?",
            (now, uid),
        )
        conn.execute(
            """
            INSERT OR REPLACE INTO user_devices(user_id, devices_json, device_count, updated_at)
            VALUES (?, ?, ?, ?)
            """,
            (uid, json.dumps(remaining, ensure_ascii=False), len(remaining), now),
        )
        conn.commit()

    return jsonify({"status": "ok", "count": len(remaining)})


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
    """上传 APK（Session 或 X-Admin-Key 认证）。multipart 字段 apk。"""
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
    tmp_target = APK_DIR / f".{filename}.{secrets.token_hex(6)}.tmp"
    total_size = 0
    try:
        with open(tmp_target, "wb") as f:
            while True:
                chunk = file.stream.read(65536)
                if not chunk:
                    break
                total_size += len(chunk)
                if total_size > MAX_APK_BYTES:
                    return jsonify({"error": f"文件过大 > {MAX_APK_BYTES}"}), 413
                f.write(chunk)
        os.replace(tmp_target, target)
    finally:
        if tmp_target.exists():
            tmp_target.unlink(missing_ok=True)
    return jsonify({"status": "ok", "filename": filename, "size": total_size})


@app.route("/api/admin/update-info", methods=["POST"])
def admin_update_info():
    """更新 update_info.json（Session 或 X-Admin-Key 认证）。原子写。"""
    ok, msg = _check_admin()
    if not ok:
        return jsonify({"error": msg}), 403
    payload = request.get_json(silent=True)
    if not isinstance(payload, dict):
        return jsonify({"error": "期望 application/json 对象"}), 400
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


def _get_cached_latest_release():
    """带锁缓存读取：防止 5 分钟过期瞬间多线程同时击穿 GitHub API。"""
    global _RELEASE_CACHE
    now = time.time()
    with _RELEASE_CACHE_LOCK:
        if _RELEASE_CACHE is not None:
            data, ts = _RELEASE_CACHE
            if now - ts <= _CACHE_TTL_SECONDS:
                return data
        data = _fetch_github_release()
        _RELEASE_CACHE = (data, time.time())
        return data


@app.route("/api/release/latest")
def proxy_latest_release():
    """GitHub Release 元数据代理（5 分钟缓存）。"""
    try:
        return jsonify(_get_cached_latest_release())
    except requests.RequestException as e:
        return jsonify({"error": f"GitHub API 不可用: {str(e)}"}), 502
    except Exception as e:
        return jsonify({"error": str(e)}), 500


@app.route("/api/release/apk")
def proxy_apk_download():
    """APK 下载代理（流式转发 GitHub Release asset）。"""
    tag = request.args.get("tag", "")
    if not re.fullmatch(r"v?\d+(\.\d+)*(?:-[A-Za-z0-9.]+)?", tag or ""):
        return jsonify({"error": "tag 格式非法"}), 400

    filename = request.args.get("filename") or f"xiaohedida_v{tag.lstrip('vV')}.apk"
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

    def _stream():
        try:
            for chunk in resp.iter_content(chunk_size=8192):
                if chunk:
                    yield chunk
        finally:
            resp.close()

    headers = {
        "Content-Disposition": f"attachment; filename={filename}",
    }
    raw_len = (resp.headers.get("Content-Length") or "").strip()
    if raw_len.isdigit() and int(raw_len) > 0:
        headers["Content-Length"] = raw_len

    return Response(
        stream_with_context(_stream()),
        content_type="application/vnd.android.package-archive",
        headers=headers,
    )


# ── 本地开发启动 ──────────────────────────────────────

if __name__ == "__main__":
    _ensure_db_ready()
    port = int(os.environ.get("PORT", "8000"))
    print(f"河滴答 设备同步服务启动 → 端口 {port}")
    app.run(host="0.0.0.0", port=port, debug=False)
