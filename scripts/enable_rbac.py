"""Add the Boot-managed security starter to direct project dependencies without reformatting the POM."""
from pathlib import Path
from xml.etree import ElementTree as ET
from xml.parsers import expat
import re

ROOT = Path(__file__).resolve().parents[1]
ARTIFACT = 'spring-boot-starter-security'


def patch_pom(raw):
    root = ET.fromstring(raw)
    ns = root.tag[:-len('project')]
    deps = root.findall(ns + 'dependencies')
    if len(deps) != 1:
        raise ValueError('Expected one direct project dependencies section')
    for dep in deps[0].findall(ns + 'dependency'):
        if dep.findtext(ns + 'artifactId', '').strip() == ARTIFACT:
            if (dep.findtext(ns + 'groupId', '').strip() != 'org.springframework.boot' or
                    dep.findtext(ns + 'scope', 'compile').strip() not in ('compile',)):
                raise ValueError('Check the existing security starter dependency group and scope')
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
    block = (newline + indent).join([unit+b'<dependency>', 2*unit+b'<groupId>org.springframework.boot</groupId>',
        2*unit+b'<artifactId>spring-boot-starter-security</artifactId>',
        unit+b'</dependency>', b''])
    result = raw[:pos] + block + raw[pos:]
    ET.fromstring(result)
    return result



if __name__ == '__main__':
    pom = ROOT / 'pom.xml'
    raw = pom.read_bytes()
    updated = patch_pom(raw)
    if updated != raw:
        tmp = pom.with_suffix('.xml.flowforge.tmp')
        with tmp.open('xb') as out:
            out.write(updated)
        tmp.replace(pom)
        print('Added spring-boot-starter-security')
    else:
        print('spring-boot-starter-security already present')
