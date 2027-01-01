# SPDX-License-Identifier: MIT
"""Assemble one signed deployment for all public modules and wait for Central."""
import base64
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.parse import urlencode
import uuid
import xml.etree.ElementTree as ET
from zipfile import ZipFile

from prepare import check, coordinates, pom_paths, require


def bundle(version, output):
    coordinates(version)
    check(version)
    with ZipFile(output, 'x') as archive:
        for pom in pom_paths():
            model = ET.parse(pom)
            artifact = model.findtext('{*}artifactId')
            if artifact == 'document-tests':
                continue
            group = model.findtext('{*}groupId') or model.findtext('{*}parent/{*}groupId')
            require(group == 'io.github.carstenartur', 'Unexpected namespace')
            prefix = f'{group.replace(".", "/")}/{artifact}/{version}/'
            stem = f'{artifact}-{version}'
            target = pom.parent / 'target'
            files = {stem + '.pom': pom}
            if model.findtext('{*}packaging', 'jar') == 'jar':
                for ending in ['.jar', '-sources.jar', '-javadoc.jar']:
                    name = stem + ending
                    files[name] = target / name
            for name, path in files.items():
                data = path.read_bytes()
                signature = (target / (name + '.asc')).read_bytes()
                require(data and signature.startswith(b'-----BEGIN PGP SIGNATURE-----'), name)
                archive.writestr(prefix + name, data)
                archive.writestr(prefix + name + '.asc', signature)
                for alg in ['md5', 'sha1', 'sha256', 'sha512']:
                    digest = hashlib.new(alg, data, usedforsecurity=False).hexdigest()
                    archive.writestr(prefix + name + '.' + alg, digest)


def portal(endpoint, *args):
    credentials = os.environ['CENTRAL_USERNAME'] + ':' + os.environ['CENTRAL_PASSWORD']
    token = base64.b64encode(credentials.encode()).decode()
    return subprocess.run(['curl', '--fail', '--silent', '--show-error', '--max-time', '300',
                           '--request', 'POST', '--header', '@-', *args,
                           'https://central.sonatype.com/api/v1/publisher/' + endpoint],
                          input='Authorization: Bearer ' + token + '\n',
                          text=True, stdout=subprocess.PIPE, check=True).stdout.strip()


def publish(path, version):
    query = urlencode({'publishingType': 'AUTOMATIC', 'name': f'Document Core {version}'})
    deployment = uuid.UUID(portal(f'upload?{query}', '--form',
                                  f'bundle=@{path};type=application/octet-stream'))
    print('Central deployment', deployment, flush=True)
    for _ in range(90):
        time.sleep(20)
        state = json.loads(portal(f'status?id={deployment}'))['deploymentState']
        print('Central', state, flush=True)
        if state == 'PUBLISHED':
            return
        require(state in {'PENDING', 'VALIDATING', 'VALIDATED', 'PUBLISHING'}, 'Check Central Portal')
    raise TimeoutError('Check the existing deployment before retrying')


if __name__ == '__main__':
    command, version, path = sys.argv[1:]
    coordinates(version)
    if command == 'bundle':
        bundle(version, Path(path))
    elif command == 'publish':
        require(os.environ.get('CONFIRM') == 'publish ' + version, 'Missing release confirmation')
        publish(path, version)
    else:
        raise ValueError(command)
