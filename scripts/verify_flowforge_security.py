"""Verify role and ownership persistence against a fresh loopback-only PostgreSQL container."""
import base64
from urllib.error import HTTPError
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
def server(jar, folder, number, url, password, key):
    log = folder / f"boot-{number}.log"
    env = {k: v for k, v in os.environ.items()
           if not k.upper().startswith(("SPRING_", "FLOWFORGE_", "POSTGRES_"))}
    env.update(FLOWFORGE_JWT_SECRET=key, POSTGRES_PASSWORD=password, SPRING_DATASOURCE_PASSWORD=password,
               SPRING_FLYWAY_PASSWORD=password)
    args = ["java", "-Duser.timezone=UTC", "-jar", str(jar), "--spring.profiles.active=postgres,jwt",
            "--server.address=127.0.0.1", "--server.port=0", "--spring.output.ansi.enabled=never",
            "--spring.datasource.url=" + url, "--spring.datasource.username=flowforge",
            "--spring.flyway.url=" + url, "--spring.flyway.user=flowforge",
            "--spring.docker.compose.enabled=false", "--flowforge.async.workers=1",
            "--flowforge.async.queue-capacity=4", "--flowforge.async.reconcile-interrupted=true",
            "--flowforge.delay.ms=500"]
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


class Api:
    def __init__(self, base):
        self.base = base

    def call(self, path, token=None, expected=200, body=None, method=None):
        method = method or ('POST' if body is not None else 'GET')
        headers = {'Accept': 'application/json'}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        data = None
        if body is not None:
            headers['Content-Type'] = 'application/json'
            data = json.dumps(body).encode()
        req = http.Request(self.base + path, data=data, headers=headers, method=method)
        try:
            response = CLIENT.open(req, timeout=25)
        except HTTPError as error:
            response = error
        with response:
            check(response.status == expected,
                  f'{method} {path}: expected {expected}, got {response.status}')
            if expected == 401:
                check(response.headers.get('WWW-Authenticate', '').startswith('Bearer')
                      or path == '/auth/login', 'Missing Bearer challenge')
            if expected >= 400 or expected == 204:
                return None
            return json.load(response)


F = '/workflows'
E = '/executions'
SUMMARY = '/admin/accounts/summary'


def definition(name):
    return {'id': name, 'name': name, 'tasks': [
        {'id': 'A', 'name': 'Prepare', 'type': 'DELAY'},
        {'id': 'B', 'name': 'Finish', 'type': 'LOG', 'dependencies': ['A']}]}


def visible(api, token, workflows, runs):
    actual = {item['id'] for item in api.call(F, token)}
    check(actual == set(workflows), 'Incorrect workflow visibility')
    actual = {item['executionId'] for item in api.call(E, token)}
    check(actual == set(runs), 'Incorrect execution visibility')


def verify(cid, url, password, jar, folder):
    key = base64.b64encode(secrets.token_bytes(32)).decode()
    creds = [{'email': name + '@example.org', 'password': secrets.token_hex(20)}
             for name in ('owner', 'other', 'admin')]
    wf = F + '/owner-flow'
    with server(jar, folder, 1, url, password, key) as (_, base):
        api = Api(base)
        api.call(F, expected=401)
        tickets = []
        for body in creds:
            api.call('/auth/register', expected=202, body=body)
            reply = api.call('/auth/login', body=body)
            check(reply['user']['role'] == 'USER', 'Unexpected account role')
            tickets.append(reply['accessToken'])
        a, b, admin = tickets
        check(len(set(tickets)) == 3, 'Expected three distinct sessions')
        api.call(SUMMARY, admin, 403)
        sql(cid, "UPDATE flowforge_users SET account_role='ADMIN' WHERE email='admin@example.org';")
        check(api.call(SUMMARY, admin) == {'total': 3, 'active': 3, 'admins': 1},
              'Unexpected account summary')
        api.call(SUMMARY, a, 403)
        print('OK - Three accounts and live role promotion')
        api.call(F, a, 201, definition('owner-flow'))
        api.call(F, b, 201, definition('other-flow'))
        api.call(wf, b, 404)
        api.call(wf, a, 403, method='DELETE')
        api.call(wf + '/execute', b, 404, {})
        api.call(wf + '/execute-async', b, 404, {})
        api.call(wf + '/executions', b, 404)
        check(not api.call(wf + '/executions', a), 'Unexpected run after denied requests')
        result = api.call(wf + '/execute?mode=PARALLEL', a, 201, {})
        check(result['status'] == 'COMPLETED', 'Owner execution failed')
        run = str(UUID(result['executionId']))
        receipt = api.call(wf + '/execute-async?mode=SEQUENTIAL', admin, 202, {})
        queued = str(UUID(receipt['executionId']))
        check(run != queued, 'Repeated execution ID')
        api.call(E + '/' + queued + '/cancel', b, 404, {})
        api.call(E + '/' + queued, b, 404)
        wait_for('Async owner execution did not finish',
                 lambda: api.call(E + '/' + queued, a)['status'] == 'COMPLETED')
        print('OK - Sync and async access, cancellation isolation')
        runs = {run, queued}
        visible(api, a, ['owner-flow'], runs)
        visible(api, b, ['other-flow'], [])
        visible(api, admin, ['owner-flow', 'other-flow'], runs)
        owner_id = str(UUID(api.call('/auth/me', a)['id']))
        check(sql(cid, "SELECT owner_id FROM workflow_ownership WHERE workflow_id='owner-flow';")
              == owner_id, 'Database owner mismatch')
        print('OK - Scoped lists and persisted owner. Restarting test JVM')
    with server(jar, folder, 2, url, password, key) as (_, base):
        api = Api(base)
        check(api.call('/auth/me', a)['id'] == owner_id, 'Owner changed after restart')
        visible(api, a, ['owner-flow'], runs)
        visible(api, b, ['other-flow'], [])
        visible(api, admin, ['owner-flow', 'other-flow'], runs)
        api.call(wf, b, 404)
        for execution in runs:
            path = E + '/' + execution
            api.call(path, b, 404)
            for token in (a, admin):
                saved = api.call(path, token)
                check(saved['executionId'] == execution and saved['status'] == 'COMPLETED'
                      and saved['workflowId'] == 'owner-flow', 'Execution changed after restart')
        print('OK - Ownership and execution history survived restart')
        api.call(wf, admin, 204, method='DELETE')
        api.call(F, b, 409, definition('owner-flow'))
        visible(api, a, [], runs)
        visible(api, b, ['other-flow'], [])
        api.call(E + '/' + run, b, 404)
        api.call(E + '/' + run, a)
        print('OK - Admin deletion and retained history isolation')
        sql(cid, "UPDATE flowforge_users SET active=false WHERE email='other@example.org';")
        api.call('/auth/me', b, 401)
        api.call(F, b, 401)
        api.call('/auth/login', expected=401, body=creds[1])
        check(api.call(SUMMARY, admin)['active'] == 2, 'Expected two active accounts')
        sql(cid, "UPDATE flowforge_users SET account_role='USER' WHERE email='admin@example.org';")
        api.call(SUMMARY, admin, 403)
        api.call(E + '/' + run, admin, 404)
        print('OK - Disabled account and admin demotion enforced on existing tokens')
    return dict(accounts=3, boots=2, completedRuns=2, scopedLists=True,
                restartVerified=True, historyIsolated=True, deactivationVerified=True,
                demotionVerified=True)
def main():
    jars = [p for p in (ROOT / "target").glob("flowforge-*.jar")
            if not p.name.endswith(("-sources.jar", "-javadoc.jar", "-tests.jar"))]
    check(len(jars) == 1, "Expected one packaged FlowForge JAR. Run mvnw.cmd clean package -DskipTests")
    folder = Path(tempfile.mkdtemp(prefix="flowforge-security-", dir=ROOT / "target")).resolve()
    print("Logs and report directory:", folder)
    with database() as db:
        report = verify(*db, jars[0].resolve(), folder)
    (folder / "result.json").write_text(json.dumps(report, indent=2))
    print(json.dumps(report, indent=2))
    print("PASS - Security verification complete and temporary container removed")


if __name__ == "__main__":
    main()
