"""
河滴答 APK 发布脚本（半自动）。

将本地 APK 上传到 PythonAnywhere 服务器并写入 update_info.json。
蓝奏云链接需手动上传后取链接填入。

用法:
    python publish.py --apk xiaohedida_1.1.3.apk --version 1.1.3 \
        --changelog "1. 修复xxx\\n2. 新增xxx" \
        --lanzou-url "https://wwa.lanzoui.com/xxxxx" --lanzou-pwd "abc1"

环境变量:
    UPDATE_ADMIN_KEY   管理密钥（必填）
    SYNC_SERVER_URL    服务器地址（默认 https://hcei.pythonanywhere.com/）

可选:
    --force              标记强制更新
    --min-ver 1.1.0      最低容忍版本
    --prerelease         标记预发布
    --github-url <url>   GitHub asset 直链（加入 downloadUrls 镜像）
    --gitee-url <url>    Gitee asset 直链（加入 downloadUrls 镜像）
"""

import argparse
import os
import sys
from datetime import datetime, timezone

import requests


def main() -> None:
    p = argparse.ArgumentParser(description="河滴答 APK 发布脚本")
    p.add_argument("--apk", required=True, help="APK 文件路径")
    p.add_argument("--version", required=True, help="版本号, e.g. 1.1.3")
    p.add_argument("--changelog", required=True, help="更新日志(可用 \\n)")
    p.add_argument("--lanzou-url", help="蓝奏云链接")
    p.add_argument("--lanzou-pwd", help="蓝奏云提取码")
    p.add_argument("--force", action="store_true", help="强制更新")
    p.add_argument("--min-ver", default="0", help="最低容忍版本")
    p.add_argument("--prerelease", action="store_true", help="预发布")
    p.add_argument("--github-url", help="GitHub asset 直链(镜像)")
    p.add_argument("--gitee-url", help="Gitee asset 直链(镜像)")
    args = p.parse_args()

    key = os.environ.get("UPDATE_ADMIN_KEY", "")
    base = os.environ.get(
        "SYNC_SERVER_URL", "https://hcei.pythonanywhere.com/"
    ).rstrip("/") + "/"
    if not key:
        sys.exit("错误: 未设置 UPDATE_ADMIN_KEY 环境变量")

    apk_path = args.apk
    if not os.path.isfile(apk_path):
        sys.exit(f"错误: APK 不存在: {apk_path}")
    filename = os.path.basename(apk_path)
    apk_size = os.path.getsize(apk_path)
    headers = {"X-Admin-Key": key}

    # ① 上传 APK
    print(f"[1/2] 上传 APK: {filename} ({apk_size} bytes) ...")
    with open(apk_path, "rb") as f:
        r = requests.post(
            f"{base}api/admin/upload-apk",
            headers=headers,
            files={
                "apk": (
                    filename,
                    f,
                    "application/vnd.android.package-archive",
                )
            },
            timeout=300,
        )
    if r.status_code != 200:
        sys.exit(f"上传失败: {r.status_code} {r.text}")
    print("  上传成功:", r.json())

    # ② 构建 + 写入 update_info.json
    download_urls = [
        {"label": "主服务器", "url": f"{base}api/download/apk/{filename}"},
    ]
    if args.github_url:
        download_urls.append({"label": "GitHub", "url": args.github_url})
    if args.gitee_url:
        download_urls.append({"label": "Gitee", "url": args.gitee_url})

    network_disk = None
    if args.lanzou_url:
        network_disk = {
            "provider": "蓝奏云",
            "url": args.lanzou_url,
            "password": args.lanzou_pwd or "",
            "note": "若自动下载失败，请复制此链接到浏览器打开下载",
        }

    info = {
        "version": args.version,
        "versionName": args.version,
        "tagName": f"v{args.version}",
        "name": f"河滴答 {args.version}",
        "body": args.changelog.replace("\\n", "\n"),
        "isForced": args.force,
        "minToleratedVersion": args.min_ver,
        "isPrerelease": args.prerelease,
        "publishedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "apkSize": apk_size,
        "apkFilename": filename,
        "downloadUrls": download_urls,
        "networkDisk": network_disk,
    }

    print("[2/2] 写入 update_info.json ...")
    r = requests.post(
        f"{base}api/admin/update-info",
        headers={**headers, "Content-Type": "application/json"},
        json=info,
        timeout=30,
    )
    if r.status_code != 200:
        sys.exit(f"更新信息失败: {r.status_code} {r.text}")
    print("  发布完成:", r.json()["status"])
    print(f"  验证: curl {base}api/update/info")


if __name__ == "__main__":
    main()
