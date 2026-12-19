"""Check the dedicated local demo stack. Requires only Python 3."""
import json
import time
import uuid
from urllib.parse import urlencode
from urllib.request import Request, urlopen

GRAFANA = 'http://127.0.0.1:3000'
PROXY = GRAFANA + '/api/datasources/proxy/uid/flowforge-prom'
PROM = 'http://127.0.0.1:9090'
API = 'http://127.0.0.1:18080/api/v1/workflows'
UP = 'up{job="flowforge"}'
MODES = ('SEQUENTIAL', 'PARALLEL')


def request(url, body=None):
    data = None if body is None else json.dumps(body).encode()
    with urlopen(Request(url, data=data, headers={'Content-Type': 'application/json'}), timeout=12) as r:
        return json.load(r)


def wait(label, probe, seconds=120):
    deadline = time.monotonic() + seconds
    reason = 'no matching sample'
    while time.monotonic() < deadline:
        try:
            result = probe()
            if result:
                print('OK -', label)
                return result
        except (OSError, ValueError, KeyError) as exc:
            reason = str(exc)
        time.sleep(2)
    raise RuntimeError(f'{label} timed out ({reason})')


def query(host, expr):
    result = request(host + '/api/v1/query?' + urlencode({'query': expr}))
    if result['status'] != 'success':
        raise ValueError(result)
    return result['data']['result']


def value(host, expr):
    rows = query(host, expr)
    if len(rows) != 1:
        raise ValueError('Expected one series for ' + expr)
    return float(rows[0]['value'][1])


def counts(host):
    return {(mode, name): value(host, 'sum(' + name +
            '{job="flowforge",outcome="COMPLETED",mode="' + mode + '"})')
            for mode in MODES for name in ('flowforge_workflow_executions_total',
                                          'flowforge_workflow_duration_seconds_count')}


def main():
    print('Waiting for the demo app and monitoring services...')
    wait('Prometheus scraping FlowForge', lambda: value(PROM, UP) == 1)
    panels = wait('Grafana dashboard', lambda: request(
        GRAFANA + '/api/dashboards/uid/flowforge-overview')['dashboard']['panels'])
    if len(panels) != 11:
        raise RuntimeError('Unexpected dashboard version')
    wait('Grafana datasource', lambda: value(PROXY, UP) == 1)
    # Wait for two more scrapes so rate queries have a baseline.
    stamp = 'timestamp(' + UP + ')'
    first = value(PROM, stamp)
    wait('Fresh baseline', lambda: value(PROM, stamp) >= first + 9
         and value(PROM, UP) == 1, 45)
    before = counts(PROM)
    name = 'monitor-' + uuid.uuid4().hex[:10]
    request(API, {'id': name, 'name': 'Monitoring demo', 'tasks': [
        {'id': k, 'name': 'Step ' + k, 'type': 'DELAY'} for k in 'AB']})
    for mode in MODES:
        result = request(API + '/' + name + '/execute?mode=' + mode, {})
        if result['status'] != 'COMPLETED':
            raise RuntimeError(result)
        print(mode, result['status'], result['durationMs'], 'ms')

    def changed():
        after = counts(PROXY)
        return all(after[key] >= n + 1 for key, n in before.items())

    wait('Both counters and timer counts increased through Grafana', changed, 45)
    for panel in panels:
        for target in panel['targets']:
            if not query(PROXY, target['expr']):
                raise RuntimeError('No series for ' + panel['title'] + ' / ' + target['expr'])
    print('PASS - All 11 panels returned series through Grafana')
    print(GRAFANA + '/d/flowforge-overview')


if __name__ == '__main__':
    main()
