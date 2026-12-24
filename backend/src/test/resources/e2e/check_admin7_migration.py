"""Exercise the actual read-only preflight and two upgrades on isolated legacy rows."""

from datetime import date
import re
import check_repairs
import subprocess

import care_suite as suite
from care_suite import DATABASE, RES, sql


def run():
    assert re.fullmatch(r"zx_v1_test_[0-9a-f]{12}", DATABASE)
    sql(f"CREATE DATABASE {DATABASE} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci", create=True)
    for name in ("init.sql", "seed_data.sql"):
        source = (RES / name).read_text(encoding="utf-8-sig")
        source = re.sub(
            r"(?im)^(?:CREATE DATABASE IF NOT EXISTS elderly_care |USE elderly_care;|DROP TABLE IF EXISTS |DELETE FROM \x60menu\x60;).*$",
            "",
            source,
        )
        if re.search(
            r"(?im)^\s*(USE\s|CREATE DATABASE|DROP|DELETE|TRUNCATE|SOURCE\s)|elderly_care\s*\.", source
        ):
            raise RuntimeError("Fixture must be local to a new schema")
        sql(source)
    sql("""
        INSERT INTO intervention(id,code,status,associated_elders) VALUES
          (88001,'legacy-pending','PENDING',JSON_ARRAY('1')),
          (88002,'legacy-draft','draft',JSON_ARRAY(1)),
          (88003,'legacy-completed','completed',NULL);
        INSERT INTO intervention_record(intervention_id,elder_name) SELECT 88001,name FROM elder WHERE id=1;
    """)
    tables = [
        "user",
        "elder",
        "alert",
        "custom_config",
        "preference_config",
        "intervention",
        "intervention_record",
        "push_log",
        "operation_log",
    ]
    # Compare every original column, including status, JSON, dates and nullable IDs.
    queries = []
    for table in tables:
        columns = sql(
            f"SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() "
            f"AND table_name='{table}' ORDER BY ordinal_position"
        ).splitlines()
        fields = ",".join(chr(96) + name + chr(96) for name in columns)
        queries.append(f"SELECT {fields} FROM {table} ORDER BY id;")
    before = [sql(query) for query in queries]
    command = [
        "powershell.exe",
        "-NoProfile",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        str(suite.BACKEND.parent / "scripts/upgrade-care.ps1"),
        "-Database",
        DATABASE,
        "-Port",
        str(suite.DB_PORT),
        "-Username",
        suite.USER,
    ]
    for step in ([], ["-Apply"], ["-Apply"]):
        output = subprocess.check_output(command + step)
        assert b"88001\t1" in output and b"88002\t" not in output
        for table, snapshot, query in zip(tables, before, queries):
            assert snapshot == sql(query), table
        assert sql(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
            "AND table_name='intervention_review'"
        ) == str(int(bool(step)))
        if step:
            assert sql("SELECT COUNT(*) FROM intervention_review") == "0"
            assert (
                sql(
                    "SELECT COUNT(*) FROM intervention WHERE summary IS NOT NULL OR actual_start_time IS NOT NULL"
                )
                == "0"
            )
            assert (
                sql(
                    "SELECT COUNT(*) FROM intervention_record WHERE intervention_id=88001 AND elder_id IS NULL "
                    "AND execute_date IS NULL AND executor IS NULL"
                )
                == "1"
            )
    print(
        "PASS read-only preflight, historical pending plan flagged, 2 upgrades, 9 legacy tables unchanged"
    )

    # Verify read compatibility and an explicit new record only after the snapshots match.
    # Use a dedicated fixture login with the same local demo password as check_repairs.
    sql("""INSERT INTO user (username,password,real_name,role,status,phone,deleted)
           SELECT 'qa-stage7',password,'升级测试','admin','active','13999910001',0
           FROM user WHERE username='admin'""")
    check_repairs.BASE = f"http://127.0.0.1:{suite.PORT}/api"
    server = suite.start("legacy", enabled=False)
    try:
        api = check_repairs.api
        assert api(1, "GET", "/intervention/88001")["status"] == "PENDING"
        assert api(1, "GET", "/intervention/88002")["status"] == "draft"
        assert not api(1, "GET", "/intervention/88003").get("summary")
        original = api(1, "GET", "/intervention/records/88001")["list"][0]
        assert original["elderName"] and not original.get("elderId") and not original.get("executeDate")
        assert int(api(1, "GET", "/intervention/1")["associatedElders"][0]) == 1
        record = api(
            1,
            "POST",
            "/intervention/record",
            dict(
                interventionId=1,
                elderId=1,
                executor="升级测试",
                executeDate=date.today().isoformat() + "T00:00:00",
                rating=4,
                status="NORMAL",
            ),
        )
        assert sql("SELECT elder_id FROM intervention_record WHERE id=" + record) == "1"
        assert (
            sql("SELECT COUNT(*) FROM intervention_record WHERE intervention_id=1 AND elder_id IS NULL")
            == "2"
        )
        assert api(1, "GET", "/intervention/1")["executedCount"] == 3
        print("PASS legacy dates, name-only records, string ID arrays, append by ID, recomputed counts")
    finally:
        server.terminate()
        server.wait(timeout=25)


if __name__ == "__main__":
    run()
