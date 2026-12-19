"""Start a disposable in-memory FlowForge instance and verify real Prometheus counter deltas."""
import json
import zipfile
from urllib.error import HTTPError
import os
from pathlib import Path
import re
import socket
import subprocess
import tempfile
import time
from urllib.request import Request, build_opener, ProxyHandler

ROOT = Path(__file__).resolve().parents[1]
HTTP = build_opener(ProxyHandler({}))


def get_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


def call(url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = Request(url, data=data, headers={'Content-Type':'application/json', 'Accept':'*/*'})
    with HTTP.open(req, timeout=6) as response:
        return response.read().decode()


def sample(text, name, **tags):
    matches = []
    for line in text.splitlines():
        match = re.fullmatch(re.escape(name) + r'(?:\{(.*?)\})?\s+([^\s]+)(?:\s+.*)?', line)
        if match:
            labels = dict(re.findall(r'(\w+)="([^"]*)"', match[1] or ''))
            if all(labels.get(k) == v for k, v in tags.items()):
                matches.append(float(match[2]))
    if len(matches) != 1:
        raise RuntimeError(f'Expected one {name} {tags}, found {matches}')
    return matches[0]


def verify(api, management):
    scrape = management + '/actuator/prometheus'
    before = call(scrape)
    names = ['flowforge_workflow_executions_total', 'flowforge_workflow_duration_seconds_count']
    for name in ['flowforge_queue_capacity', 'flowforge_queue_available', 'flowforge_dispatch_active',
                 'flowforge_task_retries_total', 'flowforge_task_timeouts_total', 'flowforge_workflow_success_ratio']:
        print(name, sample(before, name))
    if not re.search(r'(?m)^flowforge_workflow_duration_seconds_bucket\{', before):
        raise RuntimeError('Latency histogram buckets missing')
    wf = 'prometheus-check'
    call(api + '/api/v1/workflows', {'id':wf,'name':'Metrics check','tasks':[
        {'id':k,'name':'Log '+k,'type':'LOG'} for k in ('a','b')]})
    for mode in ('SEQUENTIAL', 'PARALLEL'):
        result = json.loads(call(api + '/api/v1/workflows/' + wf + '/execute?mode=' + mode, {}))
        if result['status'] != 'COMPLETED':
            raise RuntimeError('Unexpected workflow result ' + result['status'])
    after = call(scrape)
    for mode in ('SEQUENTIAL', 'PARALLEL'):
        for name in names:
            tags = dict(mode=mode, outcome='COMPLETED')
            change = sample(after, name, **tags) - sample(before, name, **tags)
            if change != 1:
                raise RuntimeError(f'{mode} {name} changed by {change}, expected 1')
            print(mode, name, '+1')
    if sample(after, 'flowforge_workflow_success_ratio') != 1:
        raise RuntimeError('Expected 100% success on the isolated instance')
    return after


def inspect_jar(jar):
    with zipfile.ZipFile(jar) as z:
        libs = [name.split('/')[-1] for name in z.namelist()
                if name.startswith('BOOT-INF/lib/micrometer-registry-prometheus-')]
        if not libs:
            raise RuntimeError('Prometheus registry missing from packaged JAR. Run enable_prometheus.py and clean package.')
        print('Registry:', ', '.join(libs))
        path = 'BOOT-INF/classes/application-observability.properties'
        if path not in z.namelist():
            raise RuntimeError('Observability profile missing from packaged JAR')
        props = z.read(path).decode('utf-8-sig')
        exposure = re.search(r'(?m)^management\.endpoints\.web\.exposure\.include\s*=([^\r\n]*)', props)
        if not exposure or 'prometheus' not in [x.strip() for x in exposure[1].split(',')]:
            raise RuntimeError('Packaged observability profile does not expose prometheus')
        print('Packaged endpoints:', exposure[1])


def diagnose(api, management, log):
    for label, base in [('management', management), ('API', api)]:
        for path in ['/actuator', '/actuator/health', '/actuator/prometheus']:
            try:
                text = call(base + path)
                if path == '/actuator':
                    print(label, path, 'links:', sorted(json.loads(text).get('_links', {})))
                else:
                    print(label, path, 'HTTP 200')
            except HTTPError as e:
                print(label, path, 'HTTP', e.code)
            except (OSError, ValueError) as e:
                print(label, path, type(e).__name__)
    lines = log.read_text(errors='replace').splitlines()
    for i, line in enumerate(lines):
        if 'PrometheusMetricsExportAutoConfiguration' in line or 'PrometheusScrapeEndpoint' in line:
            print(' '.join(lines[i:i+2])[:450])
        elif any(word in line for word in ['Tomcat started on port', 'profile is active', 'profiles are active', 'Exposing ']):
            print(line[:300])


def main():
    jars = [p for p in (ROOT/'target').glob('flowforge-*.jar')
            if not p.name.endswith(('-tests.jar','-sources.jar','-javadoc.jar'))]
    if len(jars) != 1:
        raise RuntimeError('Expected one packaged JAR in target')
    inspect_jar(jars[0])
    folder = Path(tempfile.mkdtemp(prefix='prometheus-',dir=ROOT/'target'))
    print('Diagnostics:',folder)
    port, mgmt = get_port(), get_port()
    while mgmt == port:
        mgmt = get_port()
    api, management = [f'http://127.0.0.1:{n}' for n in (port, mgmt)]
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith(
        ('SPRING_', 'MANAGEMENT_', 'FLOWFORGE_', 'POSTGRES_'))}
    args = ['java','-Duser.timezone=UTC','-jar',str(jars[0]),'--spring.profiles.active=default,observability',
            '--server.address=127.0.0.1',f'--server.port={port}',f'--management.server.port={mgmt}',
            '--management.server.address=127.0.0.1','--debug','--spring.docker.compose.enabled=false']
    log = folder/'boot.log'
    with log.open('wb') as stream:
        process = subprocess.Popen(args,cwd=folder,env=env,stdout=stream,stderr=subprocess.STDOUT)
        try:
            until = time.monotonic()+120
            while time.monotonic()<until:
                if process.poll() is not None:
                    raise RuntimeError(f'Java exited. See {log}')
                if 'Started FlowforgeApplication' in log.read_text(errors='replace'):
                    break
                time.sleep(.25)
            else:
                raise TimeoutError(f'Timed out during startup. See {log}')
            try:
                (folder/'scrape.prom').write_text(verify(api,management), encoding='utf8')
            except HTTPError as error:
                print('Failed request:', error.url, 'HTTP', error.code)
                diagnose(api, management, log)
                raise SystemExit('Live verification failed. See diagnostics above.') from None
        finally:
            if process.poll() is None:
                process.kill()
            process.wait(timeout=15)
    print('PASS - Prometheus export, histogram and both execution modes verified')


if __name__=='__main__':
    main()
