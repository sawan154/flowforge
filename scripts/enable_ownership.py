"""Apply small, checked changes to the local Phase 10.5 sources."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1] / 'src/main/java/io/flowforge'
FIELD = '''
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.flowforge.security.account.WorkflowOwnership ownership;
'''

def replace(text, pattern, replacement):
    changed, count = re.subn(pattern, lambda m: replacement(m), text)
    if count != 1:
        raise ValueError(f'Expected one match for {pattern}, got {count}. Check source version.')
    return changed

def edit(name, text):
    if 'WorkflowOwnership ownership;' in text:
        required = {'WorkflowService': ['ownership.create(', 'ownership.checkWorkflow(',
            'ownership.visibleWorkflows()', 'ownership.visibleExecutions()', 'ownership.checkExecution(',
            'ownership.requireAdmin()']}.get(name, ['ownership.checkExecution('])
        if not all(x in text for x in required):
            raise ValueError('Incomplete previous edit in ' + name)
        return text
    text = replace(text, r'public\s+(?:final\s+)?class\s+' + name + r'\s*\{', lambda m: m[0]+FIELD)
    def guard(method, argtype, check):
        nonlocal text
        pattern = r'\b'+method+r'\s*\(\s*(?:@PathVariable(?:\([^)]*\))?\s+)?'+argtype+r'\s+(\w+)\s*\)\s*\{'
        text = replace(text, pattern, lambda m: m[0]+'\n        if (ownership != null) ownership.'+check+'('+m[1]+');')
    if name == 'WorkflowService':
        text = replace(text, r'workflowRepository\s*\.\s*saveIfAbsent\(\s*(\w+)\s*\)',
            lambda m: 'ownership == null ? '+m[0]+' : ownership.create('+m[1]+')')
        guard('getWorkflow','String','checkWorkflow')
        guard('getExecution','UUID','checkExecution')
        text = replace(text,r'public\s+void\s+deleteWorkflow\s*\([^)]*\)\s*\{',
            lambda m:m[0]+'\n        if (ownership != null) ownership.requireAdmin();')
        for repo,method in [('workflow','visibleWorkflows'),('execution','visibleExecutions')]:
            text = replace(text, r'return\s+'+repo+r'Repository\s*\.findAll\(\s*\);',
                lambda m:'if (ownership != null) return ownership.'+method+'();\n        '+m[0])
        if len(re.findall(r'\bgetWorkflow\s*\(',text)) < 3:
            raise ValueError('Check execution and history routing in WorkflowService')
    else:
        guard('cancel' if name == 'WorkflowCancellationController' else 'getExecution','UUID','checkExecution')
    return text

def main():
    changes = {}
    for relative in ['service/WorkflowService','api/controller/ExecutionController',
                     'api/controller/WorkflowCancellationController']:
        path = ROOT / (relative+'.java')
        raw = path.read_bytes()
        text = raw.decode('utf-8').replace('\r\n','\n')
        updated = edit(path.stem, text)
        if updated != text:
            if b'\r\n' in raw: updated = updated.replace('\n','\r\n')
            changes[path] = updated.encode('utf-8')
    for path, data in changes.items():
        path.write_bytes(data)
        print('Updated',path.name)
    if not changes: print('Ownership checks already installed')

if __name__ == '__main__':
    main()
