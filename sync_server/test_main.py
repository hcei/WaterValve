import io
import json
import os
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

import main as sync_main


class SyncServerTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = tempfile.TemporaryDirectory()
        self.data_dir = Path(self.tmp_dir.name)
        os.environ["WATERVALVE_DATA_DIR"] = str(self.data_dir)
        os.environ["SYNC_AUTH_TOKEN"] = "test-app-token-123"
        os.environ["UPDATE_ADMIN_KEY"] = "test-admin-key-456"
        sync_main.app.config["TESTING"] = True
        sync_main.reload_config_from_env()
        self.client = sync_main.app.test_client()

    def tearDown(self):
        os.environ.pop("WATERVALVE_DATA_DIR", None)
        os.environ.pop("SYNC_AUTH_TOKEN", None)
        os.environ.pop("UPDATE_ADMIN_KEY", None)
        os.environ.pop("SESSION_COOKIE_SECURE", None)
        self.tmp_dir.cleanup()

    def _app_headers(self, student_id: str | None = None) -> dict[str, str]:
        headers = {"X-App-Token": "test-app-token-123"}
        if student_id:
            headers["X-Student-Id"] = student_id
        return headers

    def _same_origin_headers(self) -> dict[str, str]:
        return {"Origin": "http://localhost"}

    def test_legacy_json_migration_and_preserve_files(self):
        devices_path = self.data_dir / "devices.json"
        banned_path = self.data_dir / "banned.json"
        devices_path.write_text(
            json.dumps(
                {
                    "10001": [{"id": "d1", "name": "3号楼2层", "isFavorite": True}],
                    "10002": [],
                },
                ensure_ascii=False,
            ),
            encoding="utf-8",
        )
        banned_path.write_text(
            json.dumps({"banned": ["10002", "10003"]}),
            encoding="utf-8",
        )

        resp = self.client.get("/api/devices/10001", headers=self._app_headers("20230001"))
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.headers.get("X-Sync-Initialized"), "true")
        self.assertEqual(len(resp.get_json()), 1)
        self.assertEqual(resp.get_json()[0]["name"], "3号楼2层")

        # 确认被迁移封禁的用户直接被 403 拦截
        banned_resp = self.client.get("/api/devices/10002", headers=self._app_headers())
        self.assertEqual(banned_resp.status_code, 403)
        self.assertEqual(banned_resp.get_json()["error"], "banned")

        # 仅在 banned.json 出现的新 userId 也应被迁移封禁
        banned_resp2 = self.client.get("/api/devices/10003", headers=self._app_headers())
        self.assertEqual(banned_resp2.status_code, 403)

        # 原 JSON 备份文件必须保留
        self.assertTrue(devices_path.exists())
        self.assertTrue(banned_path.exists())

    def test_sync_auth_and_initialized_header_lifecycle(self):
        unauth = self.client.get("/api/devices/20001")
        self.assertEqual(unauth.status_code, 401)

        # 从未同步过的用户，返回空列表且 X-Sync-Initialized=false
        first_get = self.client.get("/api/devices/20001", headers=self._app_headers("20240011"))
        self.assertEqual(first_get.status_code, 200)
        self.assertEqual(first_get.get_json(), [])
        self.assertEqual(first_get.headers.get("X-Sync-Initialized"), "false")

        # 推送一次后 X-Sync-Initialized 变为 true（即使推送为空数组也代表已上云）
        post_resp = self.client.post(
            "/api/devices/20001",
            headers=self._app_headers("20240011"),
            json={"devices": []},
        )
        self.assertEqual(post_resp.status_code, 200)
        second_get = self.client.get("/api/devices/20001", headers=self._app_headers("20240011"))
        self.assertEqual(second_get.status_code, 200)
        self.assertEqual(second_get.headers.get("X-Sync-Initialized"), "true")

    def test_usage_reporting_and_7d_window(self):
        # 上报 2 次当前用水
        r1 = self.client.post(
            "/api/usage/30001",
            headers=self._app_headers("20240099"),
            json={"deviceId": "dev-a", "deviceName": "东区1层"},
        )
        self.assertEqual(r1.status_code, 200)
        r2 = self.client.post(
            "/api/usage/30001",
            headers=self._app_headers("20240099"),
            json={"deviceId": "dev-a", "deviceName": "东区1层"},
        )
        self.assertEqual(r2.status_code, 200)

        # 人为插入一条 8 天前记录，不应计入近 7 天
        eight_days_ago = time.time() - 8 * 86400
        with sync_main._get_db() as conn:
            conn.execute(
                "INSERT INTO water_usage_events(user_id, device_id, device_name, created_at) VALUES (?, ?, ?, ?)",
                ("30001", "dev-a", "东区1层", eight_days_ago),
            )
            conn.commit()

        # 登录管理台查询
        login_resp = self.client.post(
            "/api/admin/login",
            headers=self._same_origin_headers(),
            json={"key": "test-admin-key-456"},
        )
        self.assertEqual(login_resp.status_code, 200)

        users_resp = self.client.get("/api/admin/users?q=20240099")
        self.assertEqual(users_resp.status_code, 200)
        users = users_resp.get_json()["users"]
        self.assertEqual(len(users), 1)
        self.assertEqual(users[0]["studentId"], "20240099")
        self.assertEqual(users[0]["usage7d"], 2)

        detail_resp = self.client.get("/api/admin/users/30001")
        self.assertEqual(detail_resp.status_code, 200)
        self.assertEqual(detail_resp.get_json()["user"]["usage7d"], 2)
        self.assertEqual(len(detail_resp.get_json()["recentUsage"]), 2)

    def test_admin_ban_unban_and_device_management(self):
        self.client.post(
            "/api/devices/40001",
            headers=self._app_headers("20240401"),
            json={
                "devices": [
                    {"id": "d1", "name": "1楼", "customName": "宿舍东", "isFavorite": True},
                    {"id": "d2", "name": "2楼", "customName": "", "isFavorite": False},
                ]
            },
        )

        # 未登录禁止访问管理 API
        unauth_admin = self.client.get("/api/admin/overview")
        self.assertEqual(unauth_admin.status_code, 403)

        # 登录管理台
        self.assertEqual(
            self.client.post(
                "/api/admin/login",
                headers=self._same_origin_headers(),
                json={"key": "wrong-key"},
            ).status_code,
            403,
        )
        self.assertEqual(
            self.client.post(
                "/api/admin/login",
                headers=self._same_origin_headers(),
                json={"key": "test-admin-key-456"},
            ).status_code,
            200,
        )

        # 渲染管理页 HTML
        admin_html = self.client.get("/admin")
        self.assertEqual(admin_html.status_code, 200)
        self.assertIn("河滴答 · 服务器账号管理台", admin_html.get_data(as_text=True))

        # 封禁后客户端被 403 阻断（含原因）
        ban_resp = self.client.post(
            "/api/admin/users/40001/ban",
            headers=self._same_origin_headers(),
            json={"banned": True, "reason": "恶意脚本刷接口"},
        )
        self.assertEqual(ban_resp.status_code, 200)

        get_banned = self.client.get("/api/devices/40001", headers=self._app_headers("20240401"))
        self.assertEqual(get_banned.status_code, 403)
        self.assertEqual(get_banned.get_json()["reason"], "恶意脚本刷接口")

        usage_banned = self.client.post(
            "/api/usage/40001",
            headers=self._app_headers("20240401"),
            json={"deviceId": "d1", "deviceName": "宿舍东"},
        )
        self.assertEqual(usage_banned.status_code, 403)

        # 解封后恢复
        unban_resp = self.client.post(
            "/api/admin/users/40001/ban",
            headers=self._same_origin_headers(),
            json={"banned": False},
        )
        self.assertEqual(unban_resp.status_code, 200)
        self.assertEqual(
            self.client.get("/api/devices/40001", headers=self._app_headers("20240401")).status_code,
            200,
        )

        # 删除单个设备 & 清空设备
        del_one = self.client.delete(
            "/api/admin/users/40001/devices/d1",
            headers=self._same_origin_headers(),
        )
        self.assertEqual(del_one.status_code, 200)
        self.assertEqual(del_one.get_json()["count"], 1)

        del_all = self.client.delete(
            "/api/admin/users/40001/devices",
            headers=self._same_origin_headers(),
        )
        self.assertEqual(del_all.status_code, 200)
        self.assertEqual(del_all.get_json()["count"], 0)

        after_clear = self.client.get("/api/devices/40001", headers=self._app_headers("20240401"))
        self.assertEqual(after_clear.status_code, 200)
        self.assertEqual(after_clear.get_json(), [])
        self.assertEqual(after_clear.headers.get("X-Sync-Initialized"), "true")

    def test_account_status_endpoint(self):
        self.assertEqual(self.client.get("/api/account/50001/status").status_code, 401)

        ok_resp = self.client.get(
            "/api/account/50001/status",
            headers=self._app_headers("20250001"),
        )
        self.assertEqual(ok_resp.status_code, 200)
        self.assertEqual(ok_resp.get_json()["banned"], False)

        # 登录管理台确认学号已更新，执行封禁后 status 接口立刻返回 403
        self.client.post(
            "/api/admin/login",
            headers=self._same_origin_headers(),
            json={"key": "test-admin-key-456"},
        )
        self.client.post(
            "/api/admin/users/50001/ban",
            headers=self._same_origin_headers(),
            json={"banned": True, "reason": "账号异常"},
        )
        banned_resp = self.client.get(
            "/api/account/50001/status",
            headers=self._app_headers("20250001"),
        )
        self.assertEqual(banned_resp.status_code, 403)
        self.assertEqual(banned_resp.get_json()["reason"], "账号异常")

        # 解封恢复 200
        self.client.post(
            "/api/admin/users/50001/ban",
            headers=self._same_origin_headers(),
            json={"banned": False},
        )
        unbanned_resp = self.client.get(
            "/api/account/50001/status",
            headers=self._app_headers("20250001"),
        )
        self.assertEqual(unbanned_resp.status_code, 200)
        self.assertEqual(unbanned_resp.get_json()["banned"], False)

    def test_root_health_not_shadowed_by_options(self):
        resp = self.client.get("/")
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.get_json()["status"], "ok")
        self.assertEqual(self.client.options("/").status_code, 204)

    def test_release_apk_proxy_supports_beta_tag_and_closes_upstream(self):
        fake_resp = MagicMock()
        fake_resp.headers = {}
        fake_resp.iter_content.return_value = [b"APK", b"-DATA"]
        fake_resp.raise_for_status.return_value = None

        with patch.object(sync_main.requests, "get", return_value=fake_resp) as mock_get:
            resp = self.client.get("/api/release/apk?tag=v1.1.16-beta")
            self.assertEqual(resp.status_code, 200)
            self.assertEqual(resp.data, b"APK-DATA")
            self.assertNotIn("Content-Length", resp.headers)
            mock_get.assert_called_once()
            fake_resp.close.assert_called_once()

    def test_save_devices_payload_limits_and_whitelist(self):
        too_many = {"devices": [{"id": f"d{i}", "name": "n"} for i in range(101)]}
        resp_count = self.client.post(
            "/api/devices/60001",
            headers=self._app_headers(),
            json=too_many,
        )
        self.assertEqual(resp_count.status_code, 400)

        oversized = {"devices": [{"id": "d1", "name": "x" * (130 * 1024)}]}
        resp_size = self.client.post(
            "/api/devices/60001",
            headers=self._app_headers(),
            json=oversized,
        )
        self.assertEqual(resp_size.status_code, 413)

        dirty_payload = {
            "devices": [
                {"id": "d1", "name": "1楼", "evilBlob": "bad"},
                {"id": "", "name": "missing-id"},
            ]
        }
        resp_ok = self.client.post(
            "/api/devices/60001",
            headers=self._app_headers(),
            json=dirty_payload,
        )
        self.assertEqual(resp_ok.status_code, 200)
        self.assertEqual(resp_ok.get_json()["count"], 1)

        fetched = self.client.get("/api/devices/60001", headers=self._app_headers()).get_json()
        self.assertEqual(len(fetched), 1)
        self.assertNotIn("evilBlob", fetched[0])

    def test_admin_security_cors_csrf_rate_limit_and_upload_limit(self):
        # CORS 不覆盖管理接口
        login_ok = self.client.post(
            "/api/admin/login",
            headers=self._same_origin_headers(),
            json={"key": "test-admin-key-456"},
        )
        self.assertEqual(login_ok.status_code, 200)
        self.assertNotIn("Access-Control-Allow-Origin", login_ok.headers)

        overview = self.client.get("/api/admin/overview")
        self.assertEqual(overview.status_code, 200)
        self.assertNotIn("Access-Control-Allow-Origin", overview.headers)

        # 跨源写请求被 CSRF 拦截
        csrf_resp = self.client.post(
            "/api/admin/users/no-such/ban",
            headers={"Origin": "https://evil.example"},
            json={"banned": True},
        )
        self.assertEqual(csrf_resp.status_code, 403)

        # 上传 APK 超限拦截且不落盘污染
        orig_max = sync_main.MAX_APK_BYTES
        sync_main.MAX_APK_BYTES = 16
        try:
            upload_resp = self.client.post(
                "/api/admin/upload-apk",
                headers=self._same_origin_headers(),
                data={"apk": (io.BytesIO(b"0123456789ABCDEFGH"), "xiaohedida_v1.0.0.apk")},
                content_type="multipart/form-data",
            )
            self.assertEqual(upload_resp.status_code, 413)
            self.assertFalse((sync_main.APK_DIR / "xiaohedida_v1.0.0.apk").exists())
        finally:
            sync_main.MAX_APK_BYTES = orig_max

        # 连续错误登录触发 429 限流
        for _ in range(sync_main.ADMIN_LOGIN_MAX_FAILURES):
            r = self.client.post(
                "/api/admin/login",
                headers=self._same_origin_headers(),
                json={"key": "bad-key"},
            )
            self.assertEqual(r.status_code, 403)
        limited = self.client.post(
            "/api/admin/login",
            headers=self._same_origin_headers(),
            json={"key": "test-admin-key-456"},
        )
        self.assertEqual(limited.status_code, 429)

    def test_usage_daily_stats_over_100_utc8_and_like_escape_and_release_cache(self):
        # 构造 125 条 UTC+8 凌晨 01:00（UTC 前一天 17:00）事件，验证不被 LIMIT 100 截断且归属正确 UTC+8 日期
        from datetime import datetime, timedelta, timezone

        cn_tz = timezone(timedelta(hours=8))
        now_cn = datetime.now(cn_tz)
        ts_0100_cn = datetime(
            now_cn.year, now_cn.month, now_cn.day, 1, 0, 0, tzinfo=cn_tz
        ).timestamp()
        today_cn_str = now_cn.date().isoformat()

        # 先创建两个用户验证 LIKE 通配符转义与只读节流
        self.client.get("/api/account/70001/status", headers=self._app_headers("2025%01"))
        self.client.get("/api/account/70002/status", headers=self._app_headers("20259901"))
        with sync_main._get_db() as conn:
            conn.executemany(
                """
                INSERT INTO water_usage_events(user_id, device_id, device_name, created_at)
                VALUES (?, ?, ?, ?)
                """,
                [("70001", f"d{i}", f"设备{i}", ts_0100_cn) for i in range(125)],
            )
            conn.commit()

        # 登录管理台
        self.assertEqual(
            self.client.post(
                "/api/admin/login",
                headers=self._same_origin_headers(),
                json={"key": "test-admin-key-456"},
            ).status_code,
            200,
        )

        # 搜索 "%" 不应把 20259901 扫出来
        q_resp = self.client.get("/api/admin/users?q=%25").get_json()
        self.assertEqual([u["userId"] for u in q_resp["users"]], ["70001"])

        # 详情页近 7 天按日汇总应包含全部 125 次且落到今日 UTC+8 日期，recentUsage 仍截 50 条
        detail = self.client.get("/api/admin/users/70001").get_json()
        self.assertEqual(detail["user"]["usage7d"], 125)
        self.assertEqual(len(detail["recentUsage"]), 50)
        today_bucket = next(
            d for d in detail["dailyUsage7d"] if d["date"] == today_cn_str
        )
        self.assertEqual(today_bucket["count"], 125)
        self.assertEqual(sum(d["count"] for d in detail["dailyUsage7d"]), 125)

        # /api/release/latest 缓存命中与过期刷新
        with patch.object(
            sync_main,
            "_fetch_github_release",
            side_effect=[{"tag_name": "v1.1.3"}, {"tag_name": "v1.1.4"}],
        ) as mock_fetch:
            r1 = self.client.get("/api/release/latest")
            r2 = self.client.get("/api/release/latest")
            self.assertEqual(r1.status_code, 200)
            self.assertEqual(r1.get_json()["tag_name"], "v1.1.3")
            self.assertEqual(r2.get_json()["tag_name"], "v1.1.3")
            self.assertEqual(mock_fetch.call_count, 1)

            # 模拟过期后重新拉取一次
            with sync_main._RELEASE_CACHE_LOCK:
                data, _ = sync_main._RELEASE_CACHE
                sync_main._RELEASE_CACHE = (data, time.time() - sync_main._CACHE_TTL_SECONDS - 5)
            r3 = self.client.get("/api/release/latest")
            self.assertEqual(r3.get_json()["tag_name"], "v1.1.4")
            self.assertEqual(mock_fetch.call_count, 2)


if __name__ == "__main__":
    unittest.main()
