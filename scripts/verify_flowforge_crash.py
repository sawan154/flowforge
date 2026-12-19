"""Exercise a real process crash against a fresh loopback-only PostgreSQL container."""
import json
import os
import re
import secrets
import subprocess as sp
import tempfile
import time
import urllib.request as http
from contextlib import contextmanager
from pathlib import Path
from uuid import UUID

ROOT = Path(__file__).resolve().parents[1]
CLIENT = http.build_opener(http.ProxyHandler({}))


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def wait_for(label, probe, seconds=45):
    until = time.monotonic() + seconds
    while True:
        value = probe()
        if value:
            return value
        if time.monotonic() >= until:
            raise TimeoutError(label)
        time.sleep(0.25)


def docker(*args, **kwargs):
    return sp.run(["docker", *args], check=True, stdout=sp.PIPE,
                  text=True, timeout=kwargs.pop("timeout", 30), **kwargs).stdout.strip()


def sql(cid, statement):
    return docker("exec", "-i", cid, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                  "-U", "flowforge", "-d", "flowforge", input=statement)


@contextmanager
def database():
    password = secrets.token_hex(24)
    env = dict(os.environ, POSTGRES_PASSWORD=password)
    cid = docker("run", "--rm", "-d", "-p", "127.0.0.1::5432",
                 "-e", "POSTGRES_USER=flowforge", "-e", "POSTGRES_DB=flowforge",
                 "-e", "POSTGRES_PASSWORD", "postgres:17", env=env, timeout=240)
    check(re.fullmatch("[0-9a-f]{64}", cid), "Unexpected container ID")
    print("Temporary PostgreSQL container", cid[:12])
    try:
        def ready():
            return sp.run(["docker", "exec", cid, "pg_isready", "-h", "127.0.0.1",
                           "-U", "flowforge", "-d", "flowforge"], timeout=10,
                          stdout=sp.DEVNULL).returncode == 0
        wait_for("PostgreSQL startup", ready, 90)
        binding = docker("port", cid, "5432/tcp")
        check(re.fullmatch(r"127\.0\.0\.1:\d+", binding), "Unexpected database binding")
        yield cid, "jdbc:postgresql://" + binding + "/flowforge", password
    finally:
        docker("rm", "-f", cid)


def request(base, path, body=None, expected=200):
    payload = None if body is None else json.dumps(body).encode()
    req = http.Request(base + path, data=payload, headers={"Content-Type": "application/json"})
    with CLIENT.open(req, timeout=6) as res:
        check(res.status == expected, f"{path} returned HTTP {res.status}")
        return json.load(res)


@contextmanager
def server(jar, folder, number, url, password):
    log = folder / f"boot-{number}.log"
    env = {k: v for k, v in os.environ.items()
           if not k.upper().startswith(("SPRING_", "FLOWFORGE_", "POSTGRES_"))}
    env.update(POSTGRES_PASSWORD=password, SPRING_DATASOURCE_PASSWORD=password,
               SPRING_FLYWAY_PASSWORD=password)
    args = ["java", "-Duser.timezone=UTC", "-jar", str(jar), "--spring.profiles.active=postgres",
            "--server.address=127.0.0.1", "--server.port=0", "--spring.output.ansi.enabled=never",
            "--spring.datasource.url=" + url, "--spring.datasource.username=flowforge",
            "--spring.flyway.url=" + url, "--spring.flyway.user=flowforge",
            "--spring.docker.compose.enabled=false", "--flowforge.async.workers=1",
            "--flowforge.async.queue-capacity=4", "--flowforge.async.reconcile-interrupted=true",
            "--flowforge.delay.ms=1000"]
    with log.open("wb") as output:
        proc = sp.Popen(args, env=env, cwd=folder, stdout=output, stderr=sp.STDOUT)
        try:
            def ready():
                check(proc.poll() is None, f"Java exited during startup. See {log}")
                text = log.read_text(errors="replace")
                match = re.search(r"Tomcat started on port (\d+)", text)
                if not match:
                    return None
                base = "http://127.0.0.1:" + match.group(1)
                try:
                    if request(base, "/actuator/health").get("status") == "UP":
                        return base + "/api/v1"
                except OSError:
                    pass
            base = wait_for(f"Application startup. See {log}", ready, 120)
            print(f"Boot {number} ready on {base} (PID {proc.pid})")
            yield proc, base
        finally:
            if proc.poll() is None:
                proc.kill()
            proc.wait(timeout=15)


AUDIT = """
CREATE TABLE verification_claims (id uuid NOT NULL);
CREATE FUNCTION record_claim() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO verification_claims VALUES (NEW.execution_id);
    RETURN NEW;
END;
$$;
CREATE TRIGGER record_claim AFTER UPDATE OF status ON workflow_executions
FOR EACH ROW WHEN (NEW.status = 'RUNNING' AND OLD.status IS DISTINCT FROM NEW.status)
EXECUTE FUNCTION record_claim();
"""


def submit(base, name, tasks):
    request(base, "/workflows", {"id": name, "name": name, "tasks": tasks}, 201)
    receipt = request(base, f"/workflows/{name}/execute-async?mode=SEQUENTIAL", {}, 202)
    return str(UUID(receipt["executionId"]))


def state(base, key):
    result = request(base, "/executions/" + key)
    check(result["executionId"] == key, "Execution ID mismatch")
    return result


def statuses(cid):
    return sql(cid, "SELECT status FROM workflow_executions ORDER BY workflow_id;").splitlines()


def history(cid):
    return sql(cid, """SELECT execution_id, status, started_at, completed_at, async_owner,
                       (SELECT count(*) FROM verification_claims WHERE id = execution_id)
                       FROM workflow_executions ORDER BY workflow_id;""")


def claims(cid, key):
    return int(sql(cid, f"SELECT count(*) FROM verification_claims WHERE id = '{UUID(key)}';"))


def verify(cid, url, password, jar, folder):
    with server(jar, folder, 1, url, password) as (proc, base):
        sql(cid, AUDIT)
        slow = [{"id": f"d{i}", "name": "Delay", "type": "DELAY"} for i in range(40)]
        active = submit(base, "a-interrupted", slow)
        wait_for("First task did not start", lambda: any(
            t["status"] == "RUNNING" for t in state(base, active)["tasks"]), 15)
        waiting = submit(base, "b-waiting", [{"id": "b", "name": "Record", "type": "LOG"}])
        check(statuses(cid) == ["RUNNING", "PENDING"], "Expected one active and one waiting")
        print("Crashing only the test JVM while one workflow waits")
        proc.kill()
        proc.wait(timeout=15)
    check(statuses(cid) == ["RUNNING", "PENDING"], "Unexpected database state at crash")
    check((claims(cid, active), claims(cid, waiting)) == (1, 0), "Invalid initial claim counts")
    with server(jar, folder, 2, url, password) as (_, base):
        wait_for("Database recovery", lambda: statuses(cid) == ["FAILED", "COMPLETED"])
        a, b = state(base, active), state(base, waiting)
        check(a["status"] == "FAILED" and "INTERRUPTED_ON_RESTART" in (a["errorMessage"] or ""),
              "Missing interruption reason")
        check(len(a["tasks"]) == len(slow) and all(t["status"] == "FAILED" for t in a["tasks"]),
              "Unexpected interrupted task states")
        check(b["status"] == "COMPLETED" and b["tasks"][0]["status"] == "COMPLETED",
              "Waiting workflow did not complete")
        check((claims(cid, active), claims(cid, waiting)) == (1, 1), "Unexpected recovery claims")
        saved = history(cid)
    with server(jar, folder, 3, url, password) as (_, base):
        check(state(base, active)["status"] == "FAILED", "Interrupted run changed")
        check(state(base, waiting)["status"] == "COMPLETED", "Recovered run changed")
        check(history(cid) == saved, "Repeated restart modified execution history")
    return {"interrupted": active, "recovered": waiting, "claims": [1, 1],
            "finalStatuses": ["FAILED", "COMPLETED"], "secondRestartStable": True}


def main():
    jars = [p for p in (ROOT / "target").glob("flowforge-*.jar")
            if not p.name.endswith(("-sources.jar", "-javadoc.jar", "-tests.jar"))]
    check(len(jars) == 1, "Expected one packaged FlowForge JAR. Run mvnw.cmd clean package -DskipTests")
    folder = Path(tempfile.mkdtemp(prefix="flowforge-restart-", dir=ROOT / "target")).resolve()
    print("Logs and report directory:", folder)
    with database() as db:
        report = verify(*db, jars[0].resolve(), folder)
    (folder / "result.json").write_text(json.dumps(report, indent=2))
    print(json.dumps(report, indent=2))
    print("PASS - Crash recovery verified and temporary container removed")


if __name__ == "__main__":
    main()
