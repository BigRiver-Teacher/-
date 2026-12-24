"""Regression for family dispatch messages and unknown ETA; creates a separate synthetic schema."""
import care_suite as lab
import check_repairs as client
import check_alarm as alarm


def run():
    lab.fixtures()
    client.BASE = f"http://127.0.0.1:{lab.PORT}/api"
    server = lab.start("family-progress")
    try:
        client.api(6, "PUT", "/elder/920001/primary-caregiver", dict(caregiverId=940001))
        aid = alarm.create()
        assert alarm.detail(aid, 3)["workflow_node"] == "WAIT"
        alarm.step(aid, 3, "ACCEPT", etaMinutes=8, depart=True, expectedVersion=1)
        family = alarm.detail(aid, 4)
        assert family["eta"] and family["responded_at"] and family["ownerName"]
        assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE event_key LIKE 'progress:{aid}:%' AND user_id=910004 AND title='陪护已出发' AND content LIKE '%分钟抵达%' AND content LIKE '%120%'") == "1"
        assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE event_key LIKE 'progress:{aid}:%' AND user_id=910005") == "0"
        alarm.step(aid, 3, "ARRIVE", expectedVersion=1)
        alarm.step(aid, 3, "FALL", note="现场核实（人工观察）；意识：清醒；呼吸：正常；伤情：待核实；120 联络：待核实", expectedVersion=1)
        assert any("意识：清醒" in (x.get("note") or "") for x in alarm.detail(aid, 3)["timeline"])
        assert "timeline" not in alarm.detail(aid, 4)
        for action in ("HANDOVER", "RESOLVE"):
            alarm.step(aid, 3, action, expectedVersion=1)
        alarm.step(aid, 6, "APPROVE", expectedVersion=1)
        alarm.step(aid, 3, "FOLLOW", expectedVersion=1)
        assert alarm.detail(aid, 6)["workflow_node"] == "CLOSED"
        second = alarm.create()
        alarm.step(second, 3, "ACCEPT", note="演示暂无法确定预计抵达时间", expectedVersion=1)
        assert lab.sql(f"SELECT COUNT(*) FROM care_escalation WHERE alert_id={second} AND stage='ETA_PENDING'") == "1"
        assert lab.sql(f"SELECT COUNT(*) FROM notification WHERE user_id=910004 AND event_key LIKE 'progress:{second}:%' AND content LIKE '%待核实%'") == "1"
        print("PASS: family progress, ETA fallback, privacy and closed workflow")
    finally:
        server.terminate()
        server.wait(timeout=20)


if __name__ == "__main__":
    run()
