"""Integration check with the local test-classpath adapter only. Requires mvn package."""

import time
import zipfile

import care_suite as suite
import check_repairs
from check_repairs import api


def run():
    with zipfile.ZipFile(suite.JAR) as jar:
        assert not any("FixtureGateway" in entry for entry in jar.namelist())
    check_repairs.BASE = f"http://127.0.0.1:{suite.PORT}/api"
    suite.fixtures()
    server = suite.start("fixture", fixture_gateway=True)
    try:
        for content, result in [("timeout", "FAILED"), ("reject", "FAILED"), ("accept", "SUCCESS")]:
            assert api(1, "POST", "/preference/test-push", dict(channel="sms", content=content)) == result
        assert (
            suite.sql("SELECT COUNT(*) FROM operation_log WHERE operate_type='TEST' AND status='FAILED'")
            == "2"
        )
        cfg = dict(
            channels=[dict(code="sms", enable=True)],
            levelFilters=[],
            scenes=[dict(name="FALL", enable=True, channels=["sms"])],
            templates=[dict(scene="FALL", content="original")],
        )
        api(1, "PUT", "/preference/config", cfg)
        event = api(
            1,
            "POST",
            "/alert/create",
            dict(level="medium", elderId=920001, elderName="E2E 南昌老人", alertType="FALL"),
        )
        key = f"910001:alert:{event}:SMS"
        ident = suite.sql(f"SELECT id FROM push_log WHERE delivery_key='{key}'")
        assert ident.isdigit()

        def await_result(status, request):
            for _ in range(60):
                if (
                    suite.sql(
                        f"SELECT COUNT(*) FROM push_log WHERE id={ident} AND status='{status}' AND provider_request_id='{request}'"
                    )
                    == "1"
                ):
                    return
                time.sleep(0.2)
            raise AssertionError("Missing gateway result " + status)

        await_result("FAILED", "fixture-rejected")
        api(1, "PUT", "/preference/config", dict(cfg, templates=[dict(scene="FALL", content="modified")]))
        assert api(1, "POST", "/push-log/retry/" + ident) == "PENDING"
        await_result("SUCCESS", "fixture-accepted")
        assert (
            suite.sql(
                f"SELECT COUNT(*) FROM push_log WHERE delivery_key='{key}' AND full_content='original' "
                "AND first_failure='服务商拒绝请求' AND retry_count=1 AND JSON_LENGTH(retry_history)=1"
            )
            == "1"
        )
        assert suite.sql(
            f"SELECT status FROM operation_log WHERE operate_type='DELIVERY' AND content LIKE '推送 #{ident} %' ORDER BY id"
        ).splitlines() == ["FAILED", "SUCCESS"]
        api(1, "POST", "/push-log/retry/" + ident, code=409)
        assert (
            suite.sql(
                "SELECT COUNT(*) FROM operation_log WHERE content LIKE '%13999910001%' OR content LIKE '%original%'"
            )
            == "0"
        )
        print(
            "PASS adapter timeout, refusal, recovery, idempotent snapshot, provider reference, audit and application jar isolation"
        )
    finally:
        server.terminate()
        server.wait(timeout=25)


if __name__ == "__main__":
    run()
