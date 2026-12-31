#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Inventory the Maven binaries staged by scripts/stage.py without a network dependency."""
import hashlib
import json
import xml.etree.ElementTree as ET

from architecture import EDGES, ROOT, VERSION, check

GROUP = 'io.github.carstenartur'
LICENSES = [{'license': {'id': 'MIT'}}]


def checksum(path):
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    check(digest == path.with_name(path.name + '.sha256').read_text(encoding='ascii').strip(),
          f'Staged checksum mismatch for {path.name}')
    return digest


def verify_pom(model, part, version):
    name = 'document-' + part
    check(model.findtext('{*}artifactId') == name, f'Unexpected artifact in {name}')
    if part != 'parent':
        check(model.findtext('{*}parent/{*}artifactId') == 'document-parent',
              f'Unexpected parent for {name}')
    for key, value in [('version', version), ('groupId', GROUP)]:
        check(model.findtext('{*}' + key, model.findtext('{*}parent/{*}' + key)) == value,
              f'Incorrect {key} for {name}')

    # Verify the staged descriptors too. An override can change a resolved version
    # without changing the set of artifact IDs checked by the architecture test.
    if part in EDGES:
        deps = model.findall('{*}dependencies/{*}dependency')
        expected = [(GROUP, 'document-' + item, None) for item in EDGES[part]]
    else:
        deps = model.findall('{*}dependencyManagement/{*}dependencies/{*}dependency')
        expected = [(GROUP, 'document-' + item, '${project.version}') for item in EDGES]
    found = []
    for dep in deps:
        if dep.findtext('{*}scope') == 'test':
            continue
        check(dep.findtext('{*}scope', 'compile') in ('compile', 'runtime')
              and dep.findtext('{*}type', 'jar') == 'jar'
              and dep.find('{*}classifier') is None and dep.findtext('{*}optional', 'false') == 'false',
              f'Unsupported dependency in {name}')
        found.append((dep.findtext('{*}groupId'), dep.findtext('{*}artifactId'), dep.findtext('{*}version')))
    check(len(found) == len(expected) and set(found) == set(expected), f'Unexpected dependencies in {name}')


def inventory(repository, version=VERSION):
    group_dir = repository / GROUP.replace('.', '/')
    components, dependencies, properties = [], [], []

    def purl(part):
        return f'pkg:maven/{GROUP}/document-{part}@{version}'

    for part in ('parent', 'bom', *EDGES):
        name = 'document-' + part
        directory = group_dir / name / version
        pom = directory / f'{name}-{version}.pom'
        pom_hash = checksum(pom)
        model = ET.parse(pom)
        verify_pom(model, part, version)
        if part == 'parent':
            check(model.findtext('{*}licenses/{*}license/{*}name') == 'MIT License',
                  'Review licensing before publishing the inventory')
            product = dict(type='library', name=model.findtext('{*}name'), version=version,
                           description=model.findtext('{*}description'), licenses=LICENSES,
                           externalReferences=[dict(type='vcs', url=model.findtext('{*}scm/{*}url'))])
        if part not in EDGES:
            # The parent and Maven BOM are build metadata, never runtime dependencies.
            properties.extend([dict(name=f'{GROUP}:{name}:purl', value=purl(part) + '?type=pom'),
                               dict(name=f'{GROUP}:{name}:sha256', value=pom_hash)])
            continue
        digest = checksum(directory / f'{name}-{version}.jar')
        components.append({'type': 'library', 'group': GROUP, 'name': name, 'version': version,
                           'bom-ref': purl(part), 'purl': purl(part), 'licenses': LICENSES,
                           'hashes': [{'alg': 'SHA-256', 'content': digest}]})
        dependencies.append(dict(ref=purl(part), dependsOn=[purl(dep) for dep in EDGES[part]]))

    return dict(bomFormat='CycloneDX', specVersion='1.6', version=1,
                metadata=dict(component=product, properties=properties),
                components=components, dependencies=dependencies)


if __name__ == '__main__':
    target = ROOT / 'target'
    report = inventory(target / 'repository')
    output = target / 'document-core.cdx.json'
    output.write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(f"Wrote {len(report['components'])} Maven library records to {output}")
