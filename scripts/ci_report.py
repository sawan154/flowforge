"""Local CI preflight and Surefire report generator. No external packages."""
import argparse
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = '.github/workflows/flowforge-ci.yml'
REQUIRED = [WORKFLOW, 'scripts/ci_report.py', 'pom.xml', 'mvnw',
            '.mvn/wrapper/maven-wrapper.properties', 'deploy/Dockerfile',
            'deploy/Dockerfile.dockerignore', 'deploy/HealthProbe.java',
            'scripts/verify_flowforge_image.py', 'scripts/verify_flowforge_security.py']
COLUMNS = ('tests', 'failures', 'errors', 'skipped')


def preflight():
    for item in REQUIRED:
        if not (ROOT / item).is_file():
            raise SystemExit('Missing file: ' + item)
    for item in REQUIRED:
        if item.endswith('.py'):
            compile((ROOT / item).read_bytes(), item, 'exec')
    ET.parse(ROOT / 'pom.xml')
    print('OK - Required files, Python syntax and POM XML')
    remote = subprocess.run(['git', 'remote', 'get-url', 'origin'], cwd=ROOT,
                            capture_output=True, text=True)
    match = re.fullmatch(r'(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)([\w.-]+/[\w.-]+)',
                         remote.stdout.strip().rstrip('/'))
    if match:
        slug = match[1].removesuffix('.git')
        url = f'https://github.com/{slug}/actions/workflows/flowforge-ci.yml'
        print(f'README badge: [![FlowForge CI]({url}/badge.svg?branch=main)]({url})')
    else:
        print('No standard GitHub origin detected. Local checks can still run.')


def report():
    folder = ROOT / 'target' / 'surefire-reports'
    rows = []
    for file in sorted(folder.glob('TEST-*.xml')):
        suite = ET.parse(file).getroot()
        name = re.sub(r'[^a-zA-Z0-9_.$-]', '_', suite.attrib['name'])
        rows.append((name, tuple(int(suite.attrib[k]) for k in COLUMNS)))
    totals = tuple(sum(values[i] for _, values in rows) for i in range(4))
    total, failures, errors, skipped = totals
    print(f'Tests run: {total}, Failures: {failures}, Errors: {errors}, Skipped: {skipped}')
    lines = ['## FlowForge Maven test results', '',
             f'{total} tests across {len(rows)} suites. {failures} failures, {errors} errors, {skipped} skipped.',
             '', '| Suite | Tests | Failures | Errors | Skipped |',
             '|---|---:|---:|---:|---:|']
    for name, values in rows:
        lines.append('| ' + name + ' | ' + ' | '.join(map(str, values)) + ' |')
    required = {'PostgresRepositoryTest', 'WorkflowOwnershipHttpTest', 'RoleAccessHttpTest'}
    ran = {name.split('.')[-1] for name, counts in rows if counts[0] > counts[3]}
    missing = sorted(required - ran)
    if missing:
        lines.extend(['', 'Missing or fully skipped integration suites: ' + ', '.join(missing)])
    text = '\n'.join(lines) + '\n'
    out = ROOT / 'target' / 'ci' / 'summary.md'
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(text, encoding='utf-8')
    if os.environ.get('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as stream:
            stream.write(text)
    print('Summary:', out)
    if total == 0 or failures or errors or missing:
        raise SystemExit('Review the test summary. Run the full Maven suite if reports are incomplete.')


if __name__ == '__main__':
    args = argparse.ArgumentParser()
    args.add_argument('--check', action='store_true')
    if args.parse_args().check:
        preflight()
    else:
        report()
