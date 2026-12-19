"""Bounded demo workload for the Phase 9.4 in-memory instance only."""
import time
import uuid
from verify_monitoring import API, PROM, PROXY, UP, counts, request, value, wait

SLOW = 'FlowForgeSlow'
EXPECTED = {SLOW, 'FlowForgeFailureRate', 'FlowForgeDown', 'FlowForgeQueueHigh'}


def states():
    groups = request(PROM + '/api/v1/rules?type=alert')['data']['groups']
    rules = {r['name']: r for g in groups if g['name'] == 'flowforge' for r in g['rules']}
    if set(rules) != EXPECTED:
        raise ValueError('Expected four FlowForge rules')
    for rule in rules.values():
        if rule['health'] != 'ok':
            raise ValueError(rule.get('lastError') or 'Waiting for first evaluation')
    return {name: r['state'] for name, r in rules.items()}


def idle():
    return value(PROM, UP) == 1 and all(s == 'inactive' for s in states().values())


def main():
    print('Waiting for healthy rules and a quiet one-minute window...')
    wait('All four rules inactive', idle, 135)
    stamp = 'timestamp(' + UP + ')'
    first = value(PROM, stamp)
    wait('Baseline samples', lambda: value(PROM, stamp) >= first + 9 and idle(), 100)
    before = counts(PROM)
    name = 'alert-demo-' + uuid.uuid4().hex[:10]
    request(API, {'id': name, 'name': 'Latency drill', 'tasks': [
        {'id': k, 'name': 'Step ' + k, 'type': 'DELAY'} for k in 'ABCDEFGH']})
    path = API + '/' + name
    pending = set()
    for _ in range(8):
        receipt = request(path + '/execute-async?mode=SEQUENTIAL', {})
        pending.add(receipt['executionId'])
    if len(pending) != 8:
        raise RuntimeError('Duplicate async execution IDs')
    print('Submitted eight async workflows')
    seen = False
    for i in range(12):
        for mode in ('SEQUENTIAL', 'PARALLEL'):
            result = request(path + '/execute?mode=' + mode, {})
            if result['status'] != 'COMPLETED':
                raise RuntimeError(result)
            print(i+1, mode, result['durationMs'], 'ms')
        status = states()[SLOW]
        print(SLOW, status)
        seen |= status == 'firing'

    def finished():
        for key in list(pending):
            run = request(API.rsplit('/', 1)[0] + '/executions/' + key)
            if run['status'] == 'COMPLETED':
                pending.remove(key)
            elif run['status'] in ('FAILED', 'CANCELLED'):
                raise RuntimeError(run)
        return not pending

    wait('All eight async executions completed', finished, 60)
    if not seen:
        wait('Latency alert firing', lambda: states()[SLOW] == 'firing', 35)

    def reflected():
        now = counts(PROXY)
        return all(now[k] >= v + 12 for k, v in before.items())

    wait('Grafana sees both modes', reflected, 30)
    print('Waiting for the one-minute latency window to clear. Leave the demo idle.')
    wait('All rules inactive again', idle, 105)
    print('PASS - 32 workflows completed, FlowForgeSlow fired and cleared')


if __name__ == '__main__':
    main()
