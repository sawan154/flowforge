"""Local FlowForge stack. Only operates on the flowforge-platform project."""
import argparse
import base64
import json
import os
from pathlib import Path
import secrets
import subprocess
import uuid

from verify_flowforge_security import Api, check, definition, request
from verify_monitoring import counts, value, wait, UP

ROOT = Path(__file__).resolve().parents[1]
HOME = Path.home() / '.flowforge' / 'platform'
FILE = HOME / 'settings.json'
BASE = 'http://127.0.0.1:18081'
PROM = 'http://127.0.0.1:19090'
GRAF = 'http://127.0.0.1:13000'
PROXY = GRAF + '/api/datasources/proxy/uid/flowforge-prom'
COMPOSE = ['docker', 'compose', '-p', 'flowforge-platform', '-f', 'deploy/compose.yaml']
NAMES = ('FF_SIGN_KEY', 'FF_DB_KEY', 'FF_SCRAPE_KEY', 'FF_GRAFANA_KEY')


def settings(create):
    if not FILE.exists():
        check(create, 'Missing local settings. Start the platform first.')
        HOME.mkdir(mode=0o700, parents=True, exist_ok=True)
        data = {key: secrets.token_hex(32) for key in NAMES}
        data['FF_SIGN_KEY'] = base64.b64encode(secrets.token_bytes(32)).decode()
        data['email'] = 'platform-' + uuid.uuid4().hex + '@example.org'
        data['password'] = secrets.token_hex(24)
        with os.fdopen(os.open(FILE, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'w') as out:
            json.dump(data, out)
        print('Created local credentials outside Git at', FILE)
    return json.loads(FILE.read_text())


def verify(config):
    api = Api(BASE + '/api/v1')
    check(request(BASE, '/actuator/health')['status'] == 'UP', 'Actuator is not UP')
    api.call('/workflows', expected=401)
    api.call('/workflows', config['FF_SCRAPE_KEY'], 401)
    creds = {k: config[k] for k in ('email', 'password')}
    api.call('/auth/register', expected=202, body=creds)
    token = api.call('/auth/login', body=creds)['accessToken']
    check(api.call('/auth/me', token)['role'] == 'USER', 'Unexpected demo account role')
    api.call('/admin/accounts/summary', token, 403)
    for header in (None, token):
        Api(BASE).call('/actuator/prometheus', header, 401)
    print('OK - JWT and metrics credentials are isolated')
    wait('Prometheus sees FlowForge', lambda: value(PROM, UP) == 1)
    panels = wait('Dashboard provisioned', lambda: request(
        GRAF, '/api/dashboards/uid/flowforge-overview')['dashboard']['panels'])
    check(len(panels) == 11, 'Expected 11 dashboard panels')
    wait('Grafana datasource', lambda: value(PROXY, UP) == 1)
    def rules():
        groups = request(PROM, '/api/v1/rules?type=alert')['data']['groups']
        items = [r for g in groups if g['name'] == 'flowforge' for r in g['rules']]
        return len(items) == 4 and all(r['health'] == 'ok' for r in items)
    wait('Four alert rules evaluating', rules)
    stamp = 'timestamp(' + UP + ')'
    initial = value(PROM, stamp)
    wait('Fresh scrape', lambda: value(PROM, stamp) >= initial + 4 and value(PROM, UP) == 1)
    before = counts(PROM)
    name = 'platform-' + uuid.uuid4().hex[:12]
    api.call('/workflows', token, 201, definition(name))
    for mode in ('SEQUENTIAL', 'PARALLEL'):
        run = api.call('/workflows/' + name + '/execute?mode=' + mode, token, 201, {})
        check(run['status'] == 'COMPLETED', mode + ' execution failed')
        saved = api.call('/executions/' + run['executionId'], token)
        check(saved['workflowId'] == name and saved['status'] == 'COMPLETED', 'Read-back mismatch')
        print('OK -', mode, run['durationMs'], 'ms')
    def changed():
        current = counts(PROXY)
        return all(current[k] >= n + 1 for k, n in before.items())
    wait('Grafana sees both modes and timers', changed, 50)
    print('PASS - FlowForge platform verified')
    print(GRAF + '/d/flowforge-overview')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('action', choices=['start','verify','status','stop'], default='start', nargs='?')
    action = parser.parse_args().action
    config = settings(action == 'start')
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith('COMPOSE_')}
    env.update({key:config[key] for key in NAMES})
    env['COMPOSE_DISABLE_ENV_FILE'] = '1'
    def compose(*args):
        subprocess.run(COMPOSE + list(args), cwd=ROOT, env=env, check=True)
    if action == 'stop':
        compose('down')
        return
    if action == 'status':
        compose('ps')
        return
    if action == 'start':
        compose('config','--quiet')
        try:
            compose('up','-d','--build','--wait','--wait-timeout','240')
        finally:
            compose('ps','-a')
    verify(config)


if __name__ == '__main__':
    main()
