#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Create a read-only release tree compatible with the standard Maven repository layout."""
from architecture import ROOT, VERSION, EDGES, main as architecture
from pathlib import Path
import argparse
import hashlib
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile


def stage(destination, allow_snapshot=False):
    version = VERSION.removesuffix('-SNAPSHOT') if allow_snapshot else VERSION
    if not re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+(?:-(?:alpha|beta|rc)\.[0-9]+)?', version):
        raise ValueError(f'Expected an immutable release version, received {VERSION}')
    architecture()
    files = {}
    for part in ('parent', 'bom', *EDGES):
        name = 'document-' + part
        module = ROOT if part == 'parent' else ROOT/name
        prefix = name+'-'+VERSION
        model = ET.parse(module/'pom.xml')
        if model.findtext('{*}artifactId') != name or (model.findtext('{*}version') or
                model.findtext('{*}parent/{*}version')) != VERSION:
            raise ValueError(f'Inconsistent coordinates in {module}')
        subdir = Path('io/github/carstenartur')/name/VERSION
        files[subdir/(prefix+'.pom')] = module/'pom.xml'
        if part in EDGES:
            for classifier, required in (('', '.class'), ('-sources','.java'), ('-javadoc','index.html')):
                source = module/'target'/(prefix+classifier+'.jar')
                with zipfile.ZipFile(source) as jar:
                    if not any(n.endswith(required) for n in jar.namelist()) or jar.testzip() is not None:
                        raise ValueError(f'Invalid {source}')
                files[subdir/source.name] = source
    for relative, source in files.items():
        dest = destination/relative
        dest.parent.mkdir(parents=True,exist_ok=True)
        with dest.open('xb') as out, source.open('rb') as src:
            shutil.copyfileobj(src,out)
        for alg in ('sha1','sha256','sha512'):
            with Path(str(dest)+'.'+alg).open('x',encoding='ascii') as out:
                out.write(hashlib.new(alg,dest.read_bytes()).hexdigest()+'\n')
    print(f'Staged {len(files)} artifacts for {VERSION} at {destination}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('destination', type=Path, nargs='?', default=ROOT/'target/repository')
    parser.add_argument('--allow-snapshot', action='store_true', help='allow local consumer verification')
    args = parser.parse_args()
    stage(args.destination, args.allow_snapshot)
