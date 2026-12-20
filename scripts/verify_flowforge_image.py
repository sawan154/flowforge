"""Exercise the built image using isolated, disposable Docker resources."""
import base64
import json
import os
import re
import secrets
import subprocess
import time
from contextlib import ExitStack
from pathlib import Path
from verify_flowforge_security import Api, check, definition, docker, request, sql

ROOT = Path(__file__).resolve().parents[1]
IMAGE = 'flowforge:11.1-local'


def until(label, probe, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if probe():
            print('OK -', label)
            return
        time.sleep(2)
    raise TimeoutError(label)


def state(cid):
    return json.loads(docker('inspect', '--format', '{{json .State}}', cid))


def main():
    print('Building', IMAGE)
    subprocess.run(['docker', 'build', '--file', 'deploy/Dockerfile', '--tag', IMAGE, '.'],
                   cwd=ROOT, check=True)
    meta = json.loads(docker('image', 'inspect', IMAGE))[0]
    conf = meta['Config']
    check(conf['User'] == '10001:10001', 'Unexpected runtime user')
    check(conf['Entrypoint'][0] == 'java' and conf.get('Healthcheck'), 'Incomplete image configuration')
    print('OK - Image user, entrypoint and health check')
    net = 'ff-image-' + secrets.token_hex(6)
    env = dict(os.environ, POSTGRES_PASSWORD=secrets.token_hex(24),
               FLOWFORGE_JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode())
    url = 'jdbc:postgresql://db:5432/flowforge'
    with ExitStack() as cleanup:
        docker('network', 'create', net)
        cleanup.callback(docker, 'network', 'rm', net)

        def start(*args):
            cid = docker('run', '-d', '--network', net, *args, env=env, timeout=300)
            check(re.fullmatch('[a-f0-9]{64}', cid), 'Invalid Docker container ID')
            cleanup.callback(docker, 'rm', '-fv', cid)
            return cid

        db = start('--network-alias', 'db', '-e', 'POSTGRES_USER=flowforge',
                   '-e', 'POSTGRES_DB=flowforge', '-e', 'POSTGRES_PASSWORD', 'postgres:17')
        until('Temporary PostgreSQL ready', lambda: subprocess.run(
            ['docker','exec',db,'pg_isready','-h','127.0.0.1','-U','flowforge','-d','flowforge'],
            stdout=subprocess.DEVNULL, timeout=10).returncode == 0, 100)
        env.update(SPRING_DATASOURCE_PASSWORD=env['POSTGRES_PASSWORD'],
                   SPRING_FLYWAY_PASSWORD=env['POSTGRES_PASSWORD'])
        app = start('--read-only', '--tmpfs', '/tmp:rw,nosuid,nodev,size=96m,mode=1777',
                    '--cap-drop=ALL', '--security-opt=no-new-privileges:true',
                    '--memory=768m', '-p', '127.0.0.1::8080',
                    '-e','FLOWFORGE_JWT_SECRET','-e','POSTGRES_PASSWORD',
                    '-e','SPRING_DATASOURCE_PASSWORD','-e','SPRING_FLYWAY_PASSWORD',
                    '-e','SPRING_DATASOURCE_USERNAME=flowforge','-e','SPRING_FLYWAY_USER=flowforge',
                    '-e','SPRING_DATASOURCE_URL='+url,'-e','SPRING_FLYWAY_URL='+url,meta['Id'])
        def healthy():
            current = state(app)
            check(current['Running'], 'Application stopped during boot')
            return current['Health']['Status'] == 'healthy'
        try:
            until('Docker health check', healthy, 150)
            binding = docker('port', app, '8080/tcp')
            check(re.fullmatch(r'127\.0\.0\.1:\d+', binding), 'Expected a loopback-only port')
            base = 'http://' + binding
            check(request(base, '/actuator/health')['status'] == 'UP', 'Actuator not UP')
            api = Api(base + '/api/v1')
            api.call('/workflows', expected=401)
            credentials = dict(email='image@example.org', password=secrets.token_hex(20))
            api.call('/auth/register', expected=202, body=credentials)
            token = api.call('/auth/login', body=credentials)['accessToken']
            identity = api.call('/auth/me', token)
            check(identity['role'] == 'USER', 'Unexpected default role')
            api.call('/admin/accounts/summary', token, 403)
            print('OK - JWT identity, anonymous 401 and user 403')
            api.call('/workflows', token, 201, definition('image-check'))
            run = api.call('/workflows/image-check/execute?mode=PARALLEL', token, 201, {})
            check(run['status'] == 'COMPLETED', 'Workflow did not complete')
            check(sql(db, "SELECT owner_id FROM workflow_ownership WHERE workflow_id='image-check';")
                  == identity['id'], 'Incorrect database owner')
            print('OK - Workflow completed and PostgreSQL owner verified')
            docker('stop', '-t', '45', app, timeout=60)
            final = state(app)
            check(not final['Running'] and not final['OOMKilled'] and final['ExitCode'] in (0,143),
                  'Unexpected shutdown exit code ' + str(final['ExitCode']))
            print('OK - Container stopped, exit code', final['ExitCode'])
        except Exception:
            logs = subprocess.run(['docker','logs','--tail','80',app], capture_output=True,
                                  text=True, errors='replace', timeout=15)
            text = logs.stdout + logs.stderr
            for secret in (env['POSTGRES_PASSWORD'], env['FLOWFORGE_JWT_SECRET']):
                text = text.replace(secret, '[redacted]')
            print(text)
            raise
    print('PASS - Image verified and temporary resources removed')
    print('Local image:', IMAGE, meta['Id'][:19])


if __name__ == '__main__':
    main()
