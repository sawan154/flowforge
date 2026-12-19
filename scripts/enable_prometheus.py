"""Add the Boot-managed registry to direct project dependencies without reformatting the POM."""
from pathlib import Path
from xml.etree import ElementTree as ET
from xml.parsers import expat
import re

ROOT = Path(__file__).resolve().parents[1]
ARTIFACT = 'micrometer-registry-prometheus'


def patch_pom(raw):
    # Normalize only XML whitespace before the declaration. Keep a UTF-8 BOM
    # in place and calculate byte offsets against the normalized document.
    raw = re.sub(rb'\A(\xef\xbb\xbf)?[ \t\r\n]+(?=<\?xml[ \t\r\n])', rb'\1', raw, count=1)
    root = ET.fromstring(raw)
    ns = root.tag[:-len('project')]
    deps = root.findall(ns + 'dependencies')
    if len(deps) != 1:
        raise ValueError('Expected one direct project dependencies section')
    for dep in deps[0].findall(ns + 'dependency'):
        if dep.findtext(ns + 'artifactId', '').strip() == ARTIFACT:
            if (dep.findtext(ns + 'groupId', '').strip() != 'io.micrometer' or
                    dep.findtext(ns + 'scope', 'compile').strip() not in ('runtime', 'compile')):
                raise ValueError('Check the existing Prometheus dependency group and scope')
            return raw
    parser = expat.ParserCreate()
    stack, offsets = [], []
    def end(name):
        if stack == ['project', 'dependencies']:
            offsets.append(parser.CurrentByteIndex)
        stack.pop()
    parser.StartElementHandler = lambda name, attrs: stack.append(name)
    parser.EndElementHandler = end
    parser.Parse(raw, True)
    if len(offsets) != 1 or not raw[offsets[0]:].startswith(b'</dependencies>'):
        raise ValueError('Could not safely locate the dependency list')
    pos = offsets[0]
    newline = b'\r\n' if b'\r\n' in raw else b'\n'
    indent = re.match(rb'[ \t]*', raw[raw.rfind(b'\n', 0, pos)+1:pos]).group()
    unit = b'\t' if b'\t' in indent else b'    '
    block = (newline + indent).join([unit+b'<dependency>', 2*unit+b'<groupId>io.micrometer</groupId>',
        2*unit+b'<artifactId>micrometer-registry-prometheus</artifactId>',
        2*unit+b'<scope>runtime</scope>', unit+b'</dependency>', b''])
    result = raw[:pos] + block + raw[pos:]
    ET.fromstring(result)
    return result


def main():
    pom = ROOT / 'pom.xml'
    profile = ROOT / 'src/main/resources/application-observability.properties'
    raw, original = pom.read_bytes(), profile.read_bytes()
    updated = patch_pom(raw)
    pattern = rb'(?m)^([ \t]*management\.endpoints\.web\.exposure\.include[ \t]*=[ \t]*)([^\r\n]*)'
    matches = list(re.finditer(pattern, original))
    if len(matches) != 1 or not re.search(rb'(?m)^management\.server\.address=127\.0\.0\.1\s*$', original):
        raise ValueError('Expected Phase 9.1 loopback-only observability profile')
    match = matches[0]
    names = [item.strip() for item in match[2].split(b',')]
    changed = original
    if b'prometheus' not in names:
        changed = original[:match.end()] + b',prometheus' + original[match.end():]
    newline = b'\r\n' if b'\r\n' in original else b'\n'
    for key, value in [(b'management.prometheus.metrics.export.enabled', b'true'),
                       (b'management.endpoint.prometheus.access', b'read-only')]:
        line = key + b'=' + value
        existing = re.compile(rb'(?m)^[ \t]*' + re.escape(key) + rb'[ \t]*=[^\r\n]*')
        if existing.search(changed):
            changed = existing.sub(line, changed)
        else:
            changed = changed.rstrip(b'\r\n') + newline + line + newline
    for path, before, after in [(pom, raw, updated), (profile, original, changed)]:
        if before != after:
            path.write_bytes(after)
        print(('Updated ' if before != after else 'Already configured ') + path.name)


if __name__ == '__main__':
    main()
