"""Admin stage 7. Run with a private MySQL test instance, like check_admin_core.py."""

import json
import sys
from datetime import date, timedelta
import care_suite as suite
import check_repairs
from check_repairs import api, photo, sessions

ROOT = "/intervention"


def plan(name="干预回归"):
    today = date.today()
    return dict(
        name=name,
        type="FALL_PREVENTION",
        priority="normal",
        leader="负责人",
        totalWeeks=2,
        frequency="每周4次",
        startDate=today.isoformat() + "T00:00:00",
        endDate=(today + timedelta(days=13)).isoformat() + "T23:59:59",
        associatedElders=[920001],
        goals=["平衡"],
        measures=["散步"],
        notes="专项测试",
    )


def baseline():
    # Only for reproducing the legacy client's requests against a pre-stage-7 jar.
    api(1, "POST", ROOT, plan())
    row = api(1, "GET", ROOT + "/list?keyword=干预回归")["list"][0]
    ident = str(row["id"])
    api(1, "PUT", ROOT + "/" + ident, dict(plan(), status="pending"))
    assert row["status"] == api(1, "GET", ROOT + "/" + ident)["status"] == "draft"
    print("REPRO 1 create/submit and edit/submit both stayed draft")
    api(1, "PUT", ROOT + "/review/" + ident, dict(result="approved", comment="核实"), 400)
    print("REPRO 2 review with old fields rejected")
    # Old review endpoint allowed arbitrary transitions. No SQL state injection.
    api(1, "PUT", ROOT + "/review/" + ident, dict(status="ongoing"))
    api(1, "PUT", ROOT + "/pause/" + ident)
    assert api(1, "GET", ROOT + "/" + ident)["status"] == "pending"
    print("REPRO 3 pause persisted pending")
    api(
        1,
        "POST",
        ROOT + "/record",
        dict(
            interventionId=ident,
            elderName="E2E 南昌老人",
            executor="验证员",
            status="NORMAL",
            rating=4,
            note="执行",
        ),
        400,
    )
    assert api(1, "GET", ROOT + "/records/" + ident)["total"] == 0
    print("REPRO 4 record without executeDate rejected, no attachments persisted")


def check():
    from concurrent.futures import ThreadPoolExecutor

    suite.sql("INSERT INTO elder(id,name,deleted) VALUES (920008,'E2E 南昌老人',0)")
    draft = api(1, "POST", ROOT, plan())
    assert draft["status"] == "draft" and draft["totalCount"] == 8
    ident = str(draft["id"])
    path = ROOT + "/" + ident

    def get():
        return api(1, "GET", path)

    def put(action, body=None, code=200, who=1):
        api(who, "PUT", f"{ROOT}/{action}/{ident}", body, code)

    api(1, "PUT", path, dict(plan(), status="ongoing"), 400)
    api(1, "PUT", path, plan("修改后"))
    assert get()["startDate"] == draft["startDate"] and get()["name"] == "修改后"
    put("start", code=409)
    put("review", dict(status="approved"), 409)
    assert get()["status"] == "draft"

    def submit(_):
        return sessions[1].put(check_repairs.BASE + ROOT + "/submit/" + ident, timeout=10).status_code

    with ThreadPoolExecutor(2) as pool:
        assert sorted(pool.map(submit, range(2))) == [200, 409]
    assert get()["status"] == "pending"
    api(1, "PUT", path, plan(), 409)
    api(1, "DELETE", path, code=409)
    put("review", dict(status="approved"), 403, 4)
    put("review", dict(status="ongoing"), 400)
    put("review", dict(status="rejected", reviewNote="  "), 400)
    put("review", dict(status="rejected", reviewNote="请完善"))
    assert get()["status"] == "draft" and get()["reviews"][0]["reviewNote"] == "请完善"
    api(1, "PUT", path, plan("再修改"))
    put("submit")
    put("review", dict(status="approved", reviewNote="通过意见"))
    p = get()
    assert p["status"] == "approved" and len(p["reviews"]) == 2
    rev = p["reviews"][0]
    assert (
        rev["reviewerName"]
        and int(rev["reviewerId"]) == 910001
        and rev["reviewedAt"]
        and rev["reviewNote"] == "通过意见"
    )
    put("start")
    assert (
        get()["status"] == "ongoing"
        and get()["actualStartTime"]
        and get()["startDate"] == draft["startDate"]
    )
    put("pause")
    assert get()["status"] == "paused"
    put("start", code=409)
    body = dict(
        interventionId=ident,
        elderId=920001,
        elderName="错误快照",
        executor="测试员",
        status="NORMAL",
        rating=4,
        note="私密备注",
    )
    record = ROOT + "/record"
    missing = sessions[1].post(check_repairs.BASE + record, json=body, timeout=10).json()
    assert missing["code"] == 400 and "执行日期" in missing["message"], missing
    body["executeDate"] = date.today().isoformat() + "T00:00:00"
    api(1, "POST", record, body, 409)
    put("resume")
    assert get()["status"] == "ongoing" and not get().get("pausedAt")
    put("complete", dict(summary="总结", rating=5), 400)
    print("PASS 新建、编辑、并发提交、越级拦截、审核、开始、暂停、恢复")

    def part(data):
        return ("record", ("record.json", json.dumps(data), "application/json"))

    def rows():
        return api(1, "GET", ROOT + "/records/" + ident)["list"]

    from io import BytesIO
    from PIL import Image
    import subprocess
    import imageio_ffmpeg

    image = photo("blue")
    jpeg = BytesIO()
    Image.new("RGB", (32, 32), "green").save(jpeg, "JPEG")
    pdf = BytesIO()
    Image.new("RGB", (32, 32), "orange").save(pdf, "PDF")
    mp4 = suite.FOLDER / "test.mp4"
    subprocess.run(
        [
            imageio_ffmpeg.get_ffmpeg_exe(),
            "-loglevel",
            "error",
            "-f",
            "lavfi",
            "-i",
            "color=blue:size=32x32:duration=0.2",
            "-c:v",
            "mpeg4",
            str(mp4),
        ],
        check=True,
    )
    for invalid in [
        dict(status="other"),
        dict(rating=0),
        dict(rating=4.8),
        dict(executeDate="0999-12-30T06:00:00"),
        dict(elderId=920008),
        dict(attachments=["fake.png"]),
    ]:
        api(1, "POST", record, dict(body, **invalid), 400)
    for bad in [
        [image, ("bad.jpg", b"broken", "image/jpeg")],
        [("foo.pdf", image[1], "application/pdf")],
        [("bad.pdf", b"%PDF-1.7 invalid", "application/pdf")],
        [("bad.mp4", mp4.read_bytes()[:32], "video/mp4")],
        [("mismatch.png", image[1], "image/jpeg")],
        [image] * 6,
        [("huge.png", b"0" * (10 * 1024 * 1024 + 1), "image/png")],
    ]:
        api(1, "POST", record, files=[part(body)] + [("files", f) for f in bad], code=400)
    assert not rows() and not any(f.is_file() for f in (suite.FOLDER / "private/intervention").rglob("*"))
    rid = api(1, "POST", record, files=[part(body), ("files", image)])
    first = rows()[0]
    assert int(first["elderId"]) == 920001 and first["elderName"] == "E2E 南昌老人"
    kept = first["attachments"]
    item = record + "/" + rid
    suffix = "/attachments/" + kept[0].split(":")[0]
    assert sessions[1].get(check_repairs.BASE + item + suffix, timeout=10).content == image[1]
    api(4, "GET", item + suffix, code=403)
    api(2, "GET", item + suffix, code=403)
    assert not api(2, "GET", ROOT + "/records/" + ident)["list"][0].get("attachments")
    assert not api(2, "GET", path).get("reviews")
    group = api(1, "POST", ROOT, dict(plan("混合范围"), associatedElders=[920001, 920008]))
    group_id = str(group["id"])
    hidden = api(2, "GET", ROOT + "/list?keyword=混合范围")
    assert hidden["total"] == 0 and hidden["list"] == [], hidden["total"]
    assert api(2, "GET", ROOT + "/list?keyword=再修改")["total"] == 1
    api(2, "GET", ROOT + "/" + group_id, code=403)
    api(2, "GET", ROOT + "/records/" + group_id, code=403)
    api(2, "POST", ROOT, dict(plan(), associatedElders=[920008]), code=403)
    api(1, "DELETE", ROOT + "/" + group_id)
    api(1, "PUT", item, dict(body, rating=5))
    assert rows()[0]["attachments"] == kept
    extra = [
        photo("red"),
        ("training.jpg", jpeg.getvalue(), "image/jpeg"),
        ("测试.pdf", pdf.getvalue(), "application/pdf"),
        ("test.mp4", mp4.read_bytes(), "video/mp4"),
    ]
    api(1, "PUT", item, files=[part(body)] + [("files", f) for f in extra])
    stored = rows()[0]["attachments"]
    assert len(stored) == 5
    api(1, "PUT", item, files=[part(body), ("files", photo("orange"))], code=400)
    assert rows()[0]["attachments"] == stored
    for entry, (name, data, mime) in zip(stored[1:], extra):
        digest, filename = entry.split(":", 1)
        response = sessions[1].get(check_repairs.BASE + item + "/attachments/" + digest, timeout=10)
        assert name == filename and response.content == data and response.headers["Content-Type"] == mime
    second = api(1, "POST", record, dict(body, status="ABNORMAL", rating=3))
    api(1, "GET", record + "/" + second + suffix, code=404)
    api(1, "PUT", item, dict(body, attachments=[]))
    api(1, "GET", item + suffix, code=404)
    assert not any(f.is_file() for f in (suite.FOLDER / "private/intervention").rglob("*"))
    assert len(rows()) == 2
    p = get()
    assert (p["executedCount"], p["progress"], p["abnormalCount"], p["avgExecRating"]) == (2, 25, 1, 3.5), p
    api(1, "PUT", record + "/" + second, dict(body, status="SKIPPED", rating=2))
    p = get()
    assert (p["executedCount"], p["progress"], p["abnormalCount"], p["avgExecRating"]) == (1, 12, 0, 3)
    api(1, "PUT", record + "/" + second, dict(body, status="PARTIAL", rating=3))
    assert get()["executedCount"] == 2
    for bad in [
        dict(summary="缺评分"),
        dict(summary="", rating=3),
        dict(summary="总结", rating=6),
        dict(summary="总结", rating=3.7),
    ]:
        put("complete", bad, 400)
    put("complete", dict(summary="阶段总结", rating=5))
    p = get()
    assert (
        p["status"] == "completed"
        and p["completedBy"]
        and p["completedAt"]
        and p["summary"] == "阶段总结"
        and p["progress"] == 25
    )
    api(1, "PUT", item, body, 409)
    put("pause", code=409)
    success = suite.sql(
        f"SELECT operate_type FROM operation_log WHERE module='干预方案' AND status='SUCCESS' AND content LIKE '方案 #{ident} %' ORDER BY id"
    ).splitlines()
    assert (
        success
        == (
            "INSERT UPDATE SUBMIT REJECT UPDATE SUBMIT APPROVE START PAUSE RESUME RECORD_ADD "
            "RECORD_EDIT RECORD_EDIT RECORD_ADD RECORD_EDIT RECORD_EDIT RECORD_EDIT COMPLETE"
        ).split()
    ), success
    print("PASS 日期、同名隔离、附件校验与回滚、下载权限、保留与移除、进度和完成总结")
    draft = api(1, "POST", ROOT, plan())
    api(1, "DELETE", ROOT + "/" + str(draft["id"]))
    for actions in [[], ["start"], ["start", "pause"]]:
        p = api(1, "POST", ROOT, dict(plan(), submitForReview=True))
        assert p["status"] == "pending"
        ident = str(p["id"])
        path = ROOT + "/" + ident
        put("review", dict(status="approved"))
        for action in actions:
            put(action)
        put("terminate", dict(reason=" "), 400)
        put("terminate", dict(reason="提前终止"))
        p = get()
        assert (
            p["status"] == "terminated"
            and p["terminatedBy"]
            and p["terminatedAt"]
            and p["terminationReason"] == "提前终止"
        )
    print("PASS 草稿删除、创建并提交、通过/执行/暂停后终止")


def audits():
    def add(path, body):
        return api(1, "POST", "/" + path, body)

    device = dict(deviceSn="AUDIT7", deviceType="SENSOR", deviceName="设备甲")
    add("device", device)
    uid = api(1, "GET", "/device/list?deviceSn=AUDIT7")["list"][0]["id"]
    api(1, "PUT", f"/device/{uid}", dict(device, deviceName="设备乙"))
    add("device/bind", dict(deviceId=str(uid), elderId="920001"))
    api(1, "POST", "/device/bind", dict(deviceId=str(uid), elderId="920001"), 409)
    add("device/unbind?deviceId=" + str(uid), None)
    api(1, "DELETE", f"/device/{uid}")
    for path in ("caregiver", "expert"):
        data = dict(
            name="审计人员", status="ACTIVE", phone="13999917777", title="医师", position="CAREGIVER"
        )
        add(path, data)
        uid = suite.sql(f"SELECT MAX(id) FROM {path}")
        api(1, "PUT", f"/{path}/{uid}", dict(data, name="审计修改"))
        api(1, "PUT", f"/{path}/{uid}", dict(data, status="INACTIVE"))
        api(1, "DELETE", f"/{path}/{uid}")
    space = dict(name="审计空间", building="楼", floor="1", occupancyStatus="occupied", elderId=920001)
    add("space", space)
    sid = suite.sql("SELECT MAX(id) FROM space")
    api(1, "PUT", "/space/" + sid, dict(space, name="修改空间"))
    api(1, "PUT", "/space/" + sid, dict(space, elderId=920003))
    api(1, "DELETE", "/space/" + sid)
    data = dict(
        elderName="台账审计",
        alertType="FALL",
        action="上门",
        description="私密备注",
        result="待跟进",
        community="测试社区",
    )
    cid = api(
        1,
        "POST",
        "/community",
        files=[("record", ("r.json", json.dumps(data), "application/json")), ("files", photo("purple"))],
    )
    api(1, "PUT", "/community/" + cid, dict(data, attachments=[]))
    api(1, "PUT", "/community/review/" + cid, dict(reviewStatus="APPROVED"))
    api(1, "DELETE", "/community/" + cid)
    rejected = api(1, "GET", "/log/list?module=设备&status=failed")["list"]
    assert len(rejected) == 1 and rejected[0]["operateType"] == "BIND" and "409" in rejected[0]["content"]
    expected = {
        "设备": "INSERT UPDATE BIND UNBIND DELETE",
        "陪护人员": "INSERT UPDATE STATUS DELETE",
        "专家": "INSERT UPDATE STATUS DELETE",
        "空间档案": "INSERT UPDATE RESIDENT DELETE",
        "社区台账": "INSERT UPDATE ATTACH_ADD ATTACH_REMOVE STATUS DELETE",
    }
    for module, types in expected.items():
        logs = api(1, "GET", "/log/list?size=100&module=" + module)["list"]
        assert sorted(r["operateType"] for r in logs if r["status"] == "SUCCESS") == sorted(
            types.split()
        ), logs
        assert all(
            r["operator"] == "#910001" and r["operateTime"] and "#" in r["content"]
            for r in logs
            if r["status"] == "SUCCESS"
        )
    assert (
        suite.sql(
            "SELECT COUNT(*) FROM operation_log WHERE content REGEXP '13999917777|私密备注|通过意见|阶段总结|purple.png'"
        )
        == "0"
    )
    print("PASS 逐模块审计、失败回滚、敏感数据排除")


def notices():
    channels = ["app", "sms", "phone", "wechat", "email"]

    def save(ch=channels, allowed=channels, enable=True, delay=0):
        body = dict(
            channels=[dict(code=k, enable=k in ch) for k in channels],
            levelFilters=[dict(code="important", channels=allowed)],
            scenes=[
                dict(name="跌倒告警", enable=enable, channels=channels, delayMin=delay, silentMode=True)
            ],
            silentPeriods=[],
            templates=[dict(scene="跌倒检测", content="{老人姓名}在{位置}专项告警")],
            receivers=[],
        )
        api(1, "PUT", "/preference/config", body)

    def alert():
        return api(
            1,
            "POST",
            "/alert/create",
            dict(
                level="medium", elderId=920001, elderName="E2E 南昌老人", location="大厅", alertType="FALL"
            ),
        )

    def count(key):
        return int(
            suite.sql(f"SELECT COUNT(*) FROM notification WHERE event_key='alert:{key}' AND user_id=910001")
        )

    def push(key):
        return suite.sql(
            f"SELECT LOWER(channel) FROM push_log WHERE delivery_key LIKE '910001:alert:{key}:%'"
        ).splitlines()

    for kwargs in [dict(enable=False), dict(allowed=[]), dict(ch=[])]:
        save(**kwargs)
        key = alert()
        assert not count(key) and not push(key)
    for c in channels:
        save(ch=[c])
        key = alert()
        assert count(key) == int(c == "app") and push(key) == ([] if c == "app" else [c])
    save()
    key = alert()
    assert count(key) == 1 and sorted(push(key)) == sorted(channels[1:])
    assert (
        suite.sql(f"SELECT content FROM notification WHERE user_id=910001 AND event_key='alert:{key}'")
        == "E2E 南昌老人在大厅专项告警"
    )
    import time

    for _ in range(25):
        if (
            suite.sql(
                f"SELECT COUNT(*) FROM push_log WHERE delivery_key LIKE '910001:alert:{key}:%' AND status='SIMULATED'"
            )
            == "4"
        ):
            break
        time.sleep(0.5)
    else:
        raise AssertionError("模拟投递未结算")
    assert suite.sql("SELECT COUNT(*) FROM push_log WHERE status='SUCCESS'") == "0"
    suite.sql(
        "INSERT INTO push_log(channel,family_phone,status,response,full_content) VALUES('SMS','13999917777','FAILED','原始失败','测试正文')"
    )
    failed = suite.sql("SELECT MAX(id) FROM push_log")
    assert api(1, "GET", "/push-log/list?status=failed")["list"][0]["familyPhone"] == "139****7777"
    for _ in range(3):
        assert api(1, "POST", "/push-log/retry/" + failed) == "SIMULATED"
    api(1, "POST", "/push-log/retry/" + failed, code=409)
    assert (
        suite.sql(
            "SELECT CONCAT(status,response,first_failure,retry_count,JSON_LENGTH(retry_history)) FROM push_log WHERE id="
            + failed
        )
        == "FAILED原始失败原始失败33"
    )
    assert (
        suite.sql(
            "SELECT COUNT(*) FROM operation_log WHERE module='推送日志' AND operate_type='RETRY' AND status='SUCCESS'"
        )
        == "3"
    )
    assert (
        suite.sql("SELECT COUNT(*) FROM operation_log WHERE operate_type='DELIVERY' AND status='SUCCESS'")
        == "0"
    )
    simulated = api(1, "GET", "/log/list?status=simulated")["list"]
    assert simulated and all(r["status"] == "SIMULATED" for r in simulated)
    assert api(1, "GET", "/log/list?size=200")["total"] > 0
    api(1, "POST", "/preference/rest")
    assert (
        suite.sql("SELECT COUNT(*) FROM operation_log WHERE module='通知偏好' AND operate_type='RESET'")
        == "1"
    )
    key = alert()
    content = suite.sql(
        f"SELECT content FROM notification WHERE user_id=910001 AND event_key='alert:{key}'"
    )
    assert content.startswith("【朝夕护行】E2E 南昌老人于") and "在大厅发生疑似跌倒" in content, content
    assert push(key) == ["wechat"]
    save(delay=30)
    key = alert()
    assert (
        count(key) == 0
        and suite.sql(
            f"SELECT COUNT(*) FROM care_delivery WHERE event_key='alert:{key}' AND due_at>NOW() AND user_id=910001"
        )
        == "1"
    )
    print("PASS 各渠道、场景、等级、模板、模拟、原始失败、重试上限及审计")
    return key


def restart(key):
    import time

    # Advance only the test event's due time while stopped. Never change its business status.
    suite.sql(
        f"UPDATE care_delivery SET due_at=NOW() WHERE event_key='alert:{key}'; UPDATE push_log SET due_at=NOW() WHERE delivery_key LIKE '%:alert:{key}:%'"
    )
    server = suite.start("stage7-restart")
    try:
        for _ in range(40):
            actual = suite.sql(
                f"SELECT COUNT(*) FROM notification WHERE user_id=910001 AND event_key='alert:{key}'; SELECT COUNT(*) FROM push_log WHERE delivery_key LIKE '910001:alert:{key}:%' AND status='SIMULATED'"
            )
            if actual.splitlines() == ["1", "4"]:
                break
            time.sleep(0.5)
        else:
            raise AssertionError(actual)
        print("PASS 重启后补发、按事件和收件人去重")
    finally:
        server.terminate()
        server.wait(timeout=25)


if __name__ == "__main__":
    assert suite.DATABASE.startswith("zx_v1_test_")
    check_repairs.BASE = f"http://127.0.0.1:{suite.PORT}/api"
    print(suite.DATABASE, suite.FOLDER, flush=True)
    suite.fixtures()
    server = suite.start("stage7")
    try:
        if "--baseline" in sys.argv:
            baseline()
        else:
            check()
            audits()
            key = notices()
    finally:
        server.terminate()
        server.wait(timeout=25)
    if "--baseline" not in sys.argv:
        restart(key)
