# SPDX-License-Identifier: MIT
"""Rehearse Maven's tag and next POMs in an isolated, remote-free repository."""
from pathlib import Path
import json
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

MODULES = ['document-analysis', 'document-bom', 'document-core', 'document-desktop', 'document-fo', 'document-ipp', 'document-pcl', 'document-pdf', 'document-print', 'document-pwg', 'document-render', 'document-svg', 'document-tests']
PROJECT = 'document-core'
SIDE_FILES = []


def require(ok, message):
    if not ok:
        raise ValueError(message)


def coordinates(version):
    require(re.fullmatch(r'(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)', version),
            'Expected an unprefixed stable version X.Y.Z')
    prefix, patch = version.rsplit('.', 1)
    return version + '-SNAPSHOT', prefix + '.' + str(int(patch) + 1) + '-SNAPSHOT'


def pom_paths():
    return [Path('pom.xml')] + [Path(m, 'pom.xml') for m in MODULES]


def check(expected):
    for path in pom_paths():
        pom = ET.parse(path)
        v = pom.findtext('{*}version') or pom.findtext('{*}parent/{*}version')
        require(v == expected, f'{path} has version {v}, expected {expected}')
        for dep in pom.findall('{*}dependencies/{*}dependency'):
            if dep.findtext('{*}artifactId') == 'afp':
                require(dep.findtext('{*}version') == expected, 'AFP dependency mismatch')
    for f in SIDE_FILES:
        text = Path(f).read_text()
        if f.endswith('.json'):
            pkg = json.loads(text)
            require(pkg['version'] == expected, f)
            if 'packages' in pkg:
                require(pkg['packages']['']['version'] == expected, f)
        else:
            require(expected in text, f)


def prepare(version, out):
    current, following = coordinates(version)
    check(current)
    out.mkdir(parents=True, exist_ok=False)
    projects = pom_paths() if PROJECT == 'document-core' else [Path('pom.xml')]
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        for path in projects:
            (tmp / path).parent.mkdir(exist_ok=True)
            shutil.copyfile(path, tmp / path)
        def run(*cmd):
            subprocess.run(cmd, check=True, cwd=tmp)
        run('git', 'init', '-q', '-b', 'candidate')
        run('git', 'add', '.')
        run('git', '-c', 'user.name=Release', '-c', 'user.email=release@example.invalid',
            'commit', '-qm', 'Isolated POM rewrite')
        run('mvn', '-B', '-ntp', 'release:prepare', '-DdryRun=true', '-Dresume=false',
            '-DpushChanges=false', '-DpreparationGoals=validate', '-Dtag=v' + version,
            '-DreleaseVersion=' + version, '-DdevelopmentVersion=' + following)
        for path in pom_paths():
            base = path.read_text()
            for suffix, target, tag in [('tag', version, 'v' + version), ('next', following, 'HEAD')]:
                if path in projects:
                    text = (tmp / (str(path) + '.' + suffix)).read_text()
                else:
                    text = base.replace('<version>' + current + '</version>',
                                        '<version>' + target + '</version>')
                    text = text.replace('<tag>HEAD</tag>', '<tag>' + tag + '</tag>')
                if PROJECT != 'document-core':
                    text = re.sub(r'<document.version>[^<]+</document.version>',
                                  '<document.version>' + version + '</document.version>', text)
                    # Published POMs resolve exclusively through Central.
                    text = re.sub(r'<repositories>\s*<repository>\s*<id>document-core-releases</id>.*?</repository>\s*</repositories>',
                                  '', text, flags=re.S)
                root = ET.fromstring(text)
                require((root.findtext('{*}version') or root.findtext('{*}parent/{*}version')) == target, str(path))
                if root.find('{*}scm') is not None:
                    require(root.findtext('{*}scm/{*}tag') == tag, 'Unexpected SCM tag')
                dest = path if suffix == 'tag' else out / path
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_text(text)
    for filename in SIDE_FILES:
        path = Path(filename)
        text = path.read_text()
        (out / path).parent.mkdir(parents=True, exist_ok=True)
        (out / path).write_text(text.replace(current, following))
        path.write_text(text.replace(current, version))
    documentation(version, following, out)
    check(version)


def documentation(version, following, out):
    def write(name, release, development=None):
        path = Path(name)
        path.write_text(release)
        (out / path).parent.mkdir(parents=True, exist_ok=True)
        (out / path).write_text(release if development is None else development)

    changes = Path('CHANGELOG.md').read_text()
    if '## Unreleased' in changes:
        changes = changes.replace('## Unreleased', '## ' + version, 1)
    require('\n## ' + version + '\n' in changes, 'Missing changelog section')
    write('CHANGELOG.md', changes, changes.replace('## ' + version, '## Unreleased\n\n## ' + version, 1))
    readme = Path('README.md').read_text()
    target = 'The next target is **' + version + '**.'
    require(target in readme, 'Missing README version marker')
    readme = re.sub(r'(<artifactId>document-bom</artifactId>\s*<version>)[^<]+',
                    lambda m: m[1] + version, readme)
    readme = readme.replace('The example targets the first stable release on Maven Central. Until it',
                            'The example uses Maven Central. Until the release')
    write('README.md', readme.replace(target, 'This release is **' + version + '**.'),
          readme.replace(target, 'The next target is **' + following.removesuffix('-SNAPSHOT') + '**.'))
    for name, pattern in [('examples/external-writer/pom.xml', r'(<document.version>)[^<]+'),
                          ('MIGRATION.md', r'(io.github.carstenartur:document-bom:)[^`]+')]:
        text, count = re.subn(pattern, lambda m: m[1] + version, Path(name).read_text())
        require(count == 1, 'Expected one version in ' + name)
        write(name, text)
    cff = re.sub(r'^version: .*\n', '', Path('CITATION.cff').read_text(), flags=re.M)
    write('CITATION.cff', cff + 'version: ' + version + '\n', cff)
    metadata = json.loads(Path('.zenodo.json').read_text())
    metadata.pop('version', None)
    write('.zenodo.json', json.dumps(dict(metadata, version=version), indent=2) + '\n',
          json.dumps(metadata, indent=2) + '\n')


if __name__ == '__main__':
    mode, version, folder = sys.argv[1:]
    current, following = coordinates(version)
    if mode == 'prepare':
        prepare(version, Path(folder))
    elif mode == 'next':
        shutil.copytree(folder, '.', dirs_exist_ok=True)
        check(following)
    else:
        raise ValueError('Unknown mode')
