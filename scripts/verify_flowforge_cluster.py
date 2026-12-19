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
    args = ["java", "-Xmx384m", "-Duser.timezone=UTC", "-jar", str(jar), "--spring.profiles.active=postgres",
            "--server.address=127.0.0.1", "--server.port=0", "--spring.output.ansi.enabled=never",
            "--spring.datasource.url=" + url, "--spring.datasource.username=flowforge",
            "--spring.flyway.url=" + url, "--spring.flyway.user=flowforge",
            "--spring.docker.compose.enabled=false", "--flowforge.async.workers=1",
            "--flowforge.async.queue-capacity=4", "--flowforge.async.reconcile-interrupted=true",
            "--flowforge.async.leases-enabled=true", "--flowforge.async.lease-seconds=15", "--flowforge.delay.ms=1000"]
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


def submit(base, name, tasks):
    request(base, "/workflows", {"id": name, "name": name, "tasks": tasks}, 201)
    receipt = request(base, f"/workflows/{name}/execute-async?mode=SEQUENTIAL", {}, 202)
    return str(UUID(receipt["executionId"]))


def state(base, key):
    result = request(base, "/executions/" + key)
    check(result["executionId"] == key, "Execution ID mismatch")
    return result



# The trigger lives only in the disposable database. Record the previous worker's
# lease at the actual ownership transition, including changes between polls.
AUDIT = """
CREATE TABLE test_events (
    id UUID, event TEXT, owner_id UUID, previous_id UUID, eligible BOOLEAN
);
CREATE FUNCTION test_dispatch_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.status = 'RUNNING' AND OLD.status IS DISTINCT FROM NEW.status THEN
    INSERT INTO test_events VALUES (NEW.execution_id, 'claim', NEW.async_owner, NULL, TRUE);
  END IF;
  IF OLD.async_owner IS NOT NULL AND OLD.async_owner IS DISTINCT FROM NEW.async_owner THEN
    INSERT INTO test_events VALUES (NEW.execution_id, 'transfer', NEW.async_owner,
        OLD.async_owner, (SELECT revoked AND expires_at <= clock_timestamp()
                          FROM flowforge_worker_leases WHERE worker_id = OLD.async_owner));
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER test_dispatch_event AFTER UPDATE ON workflow_executions
FOR EACH ROW EXECUTE FUNCTION test_dispatch_event();
"""


def snapshot(cid):
    data = sql(cid, """
        SELECT json_build_object(
          'workers', (SELECT json_object_agg(worker_id, json_build_object(
              'beat', extract(epoch from heartbeat_at), 'revoked', revoked,
              'live', NOT revoked AND expires_at > clock_timestamp()))
              FROM flowforge_worker_leases),
          'runs', (SELECT json_object_agg(execution_id, json_build_array(status, async_owner))
              FROM workflow_executions),
          'events', (SELECT json_agg(json_build_array(id,event,owner_id,previous_id,eligible))
              FROM test_events));
    """)
    return json.loads(data)


def verify_history(data, old, survivor, active, waiting, probe, followup):
    expected = {active: ["FAILED", old], waiting: ["COMPLETED", survivor],
                probe: ["COMPLETED", survivor], followup: ["COMPLETED", survivor]}
    check(data["runs"] == expected, f"Unexpected final states or owners: {data['runs']}")
    check(data["workers"][old]["revoked"] and data["workers"][survivor]["live"],
          "Expected one revoked worker and one live worker")
    events = data["events"] or []
    transfers = [e for e in events if e[1] == "transfer"]
    check(transfers == [[waiting, "transfer", survivor, old, True]],
          f"Missing, premature or duplicate ownership transfer: {transfers}")
    for key, (_, owner) in expected.items():
        claims = [e[2] for e in events if e[0] == key and e[1] == "claim"]
        check(claims == [owner], f"Unexpected claims for {key}: {claims}")


def verify(cid, url, password, jar, folder):
    with server(jar, folder, 1, url, password) as (first, a):
        sql(cid, AUDIT)  # Every snapshot reads test_events.
        initial = snapshot(cid)["workers"] or {}
        check(len(initial) == 1, "Expected one registered worker. Check Phase 8.1")
        old = next(iter(initial))
        with server(jar, folder, 2, url, password) as (second, b):
            workers = snapshot(cid)["workers"]
            check(len(workers) == 2 and old in workers, "Expected two registered workers")
            survivor = next(k for k in workers if k != old)
            check(first.pid != second.pid and a != b, "Expected distinct test servers")
            slow = [{"id": f"d{i}", "name": "Delay", "type": "DELAY"} for i in range(60)]
            fast = [{"id": "log", "name": "Record", "type": "LOG"}]
            active = submit(a, "a-running", slow)
            wait_for("A did not start", lambda: any(t["status"] == "RUNNING"
                     for t in state(a, active)["tasks"]), 20)
            waiting = submit(a, "a-waiting", fast)
            probe = submit(b, "b-healthy", fast)
            def healthy():
                data = snapshot(cid)
                leases = data["workers"]
                check(all(leases[k]["live"] for k in (old, survivor)), "Worker lost its lease early")
                check(data["runs"][active] == ["RUNNING", old] and
                      data["runs"][waiting] == ["PENDING", old], "A lost work before crash")
                return (data["runs"][probe] == ["COMPLETED", survivor] and
                        all(leases[k]["beat"] > workers[k]["beat"] for k in leases))
            wait_for("Both heartbeats must advance and B must finish its probe", healthy, 30)
            check(first.poll() is None and second.poll() is None, "A test process exited early")
            print("Both workers renewed. Stopping only test worker A, PID", first.pid)
            start = time.monotonic()
            first.kill()
            first.wait(timeout=15)

            def recovered():
                check(second.poll() is None, "Worker B exited unexpectedly")
                data = snapshot(cid)
                check(data["workers"][survivor]["live"], "Worker B lost its lease")
                return (data["runs"][active][0] == "FAILED" and
                        data["runs"][waiting][0] == "COMPLETED")
            wait_for("Timed out waiting for lease expiry and recovery", recovered, 60)
            elapsed = round(time.monotonic() - start, 2)
            failed = state(b, active)
            check(failed["status"] == "FAILED" and
                  "INTERRUPTED_ON_RESTART" in (failed.get("errorMessage") or ""),
                  "Missing interruption reason")
            check(state(b, waiting)["status"] == "COMPLETED", "Recovery not visible over HTTP")
            followup = submit(b, "b-after-failover", fast)
            wait_for("Survivor did not process new work", lambda:
                     snapshot(cid)["runs"][followup][0] == "COMPLETED", 20)
            time.sleep(3)  # Include another recovery sweep.
            data = snapshot(cid)
            verify_history(data, old, survivor, active, waiting, probe, followup)
            return {"workers": 2, "heartbeatsAdvanced": True, "failedWorker": old,
                    "survivor": survivor, "observedFailoverSeconds": elapsed,
                    "interrupted": "FAILED", "waiting": "COMPLETED",
                    "postFailover": "COMPLETED", "transfersAfterExpiry": 1,
                    "duplicateClaims": 0, "audit": data}


def main():
    jars = [p for p in (ROOT / "target").glob("flowforge-*.jar")
            if not p.name.endswith(("-sources.jar", "-javadoc.jar", "-tests.jar"))]
    check(len(jars) == 1, "Expected one packaged FlowForge JAR. Run mvnw.cmd clean package -DskipTests")
    folder = Path(tempfile.mkdtemp(prefix="flowforge-cluster-", dir=ROOT / "target")).resolve()
    print("Logs and report directory:", folder)
    with database() as db:
        report = verify(*db, jars[0].resolve(), folder)
    (folder / "result.json").write_text(json.dumps(report, indent=2))
    print(json.dumps(report, indent=2))
    print("PASS - Two-worker failover verified and temporary container removed")


if __name__ == "__main__":
    main()
