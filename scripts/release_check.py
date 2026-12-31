#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Rehearse a reactor-wide Maven release without touching the caller's Git history."""
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

from architecture import EDGES, ROOT, VERSION, check


def versions(version):
    match = re.fullmatch(r'(\d+\.\d+\.(?:\d+-(?:alpha|beta|rc)\.)?)(\d+)-SNAPSHOT', version)
    check(match, f'Unsupported development version {version}')
    prefix, number = match.groups()
    return version.removesuffix('-SNAPSHOT'), f'{prefix}{int(number)+1}-SNAPSHOT'


def verify(root, suffix, version, tag):
    pom = ET.parse(root / ('pom.xml' + suffix))
    check(pom.findtext('{*}version') == version, f'Wrong reactor version in pom.xml{suffix}')
    check(pom.findtext('{*}scm/{*}tag') == tag, f'Wrong SCM tag in pom.xml{suffix}')
    modules = [e.text for e in pom.findall('{*}modules/{*}module')]
    expected = ['document-' + key for key in ('bom', *EDGES, 'tests')]
    check(sorted(modules) == sorted(expected), 'Review reactor membership before release')
    for module in modules:
        model = ET.parse(root / module / ('pom.xml' + suffix))
        check(model.findtext('{*}artifactId') == module and
              model.findtext('{*}parent/{*}artifactId') == 'document-parent' and
              model.findtext('{*}parent/{*}version') == version and
              model.findtext('{*}version', version) == version, f'Wrong coordinates for {module}{suffix}')


def rehearse():
    if not VERSION.endswith('-SNAPSHOT'):
        verify(ROOT, '', VERSION, 'v' + VERSION)
        return
    verify(ROOT, '', VERSION, 'HEAD')
    release, next_version = versions(VERSION)
    with tempfile.TemporaryDirectory() as folder:
        # A POM-only reactor is enough for the rewrite. No credentials or Git remote.
        work = Path(folder)
        shutil.copyfile(ROOT / '.gitignore', work / '.gitignore')
        for pom in (ROOT / 'pom.xml', *ROOT.glob('document-*/pom.xml')):
            target = work / pom.relative_to(ROOT)
            target.parent.mkdir(exist_ok=True)
            shutil.copyfile(pom, target)
        def run(*cmd):
            subprocess.run(cmd, check=True, cwd=work)
        run('git', 'init', '-q', '-b', 'rehearsal')
        run('git', 'add', '.')
        run('git', '-c', 'user.name=Local rehearsal', '-c', 'user.email=local@example.invalid',
            'commit', '-qm', 'Rehearse release')
        run('mvn', '-B', '-ntp', 'release:prepare', '-DdryRun=true', '-Dresume=false',
            '-DpushChanges=false', '-DpreparationGoals=validate',
            '-DreleaseVersion=' + release, '-DdevelopmentVersion=' + next_version)
        verify(work, '.tag', release, 'v' + release)
        verify(work, '.next', next_version, 'HEAD')
        run('git', 'diff', '--exit-code', 'HEAD')
        print(f'Checked all reactor POMs for {release} and {next_version}')


if __name__ == '__main__':
    rehearse()
