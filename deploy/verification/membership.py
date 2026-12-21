"""从当前 System 可执行包加载真实成员查询。只用一次性 PostgreSQL 与合成数据。"""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import uuid
from zipfile import ZipFile

from recovery import PG, ROOT, docker, sql, wait, check


def migrate_fixture(cid):
    # 以历史租户库升级方式装载合成数据。正式查询在全部迁移安装后执行，不将逐行造数计入读基准。
    folder = ROOT / "eagle-services/eagle-system-service/src/main/resources/db/migration/system"
    for script in sorted(folder.glob("V*.sql"), key=lambda f: int(f.name[1:].split("__")[0])):
        if script.name == "V202612170001__operational_evidence.sql":
            sql(cid, "postgres", """
                insert into sys_user(account_id, username, create_time, version)
                select n,'sample'||n,case when n%2=0 then timestamp '2026-01-01'
                    else timestamp '2024-01-01' end,0 from generate_series(1,100000) n;
                insert into sys_tenant(tenant_id,name,status,create_time,max_members)
                select tenant,tenant,'ACTIVE',now(),size from (values
                    ('large1000',1000),('large10000',10000),('large100000',100000),('small',30),('empty',10)) t(tenant,size);
                insert into sys_tenant_member(tenant_id,account_id,status,joined_at,create_time)
                select tenant_id,n,'ACTIVE',now(),now() from sys_tenant cross join lateral
                    generate_series(1,max_members) n where tenant_id like 'large%' or tenant_id='small';
                insert into sys_tenant_member_role select id,7 from sys_tenant_member
                    where tenant_id like 'large%' and account_id%2=0;
            """)
        sql(cid, "postgres", "BEGIN;\n" + script.read_text() + "\nCOMMIT;")
    sql(cid, "postgres", "analyze")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", type=Path, default=Path("eagle-services/eagle-system-service/build/docker/application.jar"))
    parser.add_argument("--plans", type=Path, default=Path("build/reports/membership-plans.log"))
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as directory, ZipFile(args.jar) as archive:
        for entry in archive.namelist():
            if entry.startswith(("BOOT-INF/lib/", "BOOT-INF/classes/")) and entry.endswith((".class", ".jar")):
                archive.extract(entry, directory)
        classes = f"{directory}/BOOT-INF/classes:{directory}/BOOT-INF/lib/*"
        subprocess.run(["javac", "-proc:none", "-cp", classes, "-d", directory,
                        str(Path(__file__).with_name("MembershipProbe.java"))], check=True)
        password = uuid.uuid4().hex
        cid = docker("run", "--rm", "-d", "-p", "127.0.0.1::5432", "-e", "POSTGRES_PASSWORD="+password, PG,
                     "-c", "session_preload_libraries=auto_explain", "-c", "auto_explain.log_min_duration=0",
                     "-c", "auto_explain.log_analyze=on", "-c", "auto_explain.log_timing=off").decode().strip()
        try:
            wait(cid, PG)
            migrate_fixture(cid)
            port = docker("port", cid, "5432/tcp").decode().strip().split(":")[-1]
            subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx384m", "-cp", f"{directory}:{classes}",
                            "com.eagle.system.userrole.infrastructure.adapter.MembershipProbe", port],
                           env=dict(os.environ, SPRING_DATASOURCE_PASSWORD=password), timeout=200, check=True)
            logs = subprocess.check_output(["docker", "logs", cid], stderr=subprocess.STDOUT).decode()
            blocks = [s.split("\n20", 1)[0] for s in logs.split("plan:\n")
                      if s.lstrip().startswith("Query Text: select") and "sys_tenant_member" in s[:1400]]
            check(blocks and any("exists" in line.lower() for line in blocks), "未采集真实成员查询计划")
            args.plans.parent.mkdir(exist_ok=True, parents=True)
            args.plans.write_text("\n\n".join(blocks))
        finally:
            docker("stop", "-t", "3", cid)


if __name__ == "__main__":
    main()
