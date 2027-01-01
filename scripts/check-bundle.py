# SPDX-License-Identifier: MIT
"""Compare every signed artifact with staging and verify the actual uploaded bytes."""
from pathlib import Path
from zipfile import ZipFile
from tempfile import TemporaryDirectory
import hashlib
import json
import os
import subprocess
import sys

from sbom import inventory


def check_bundle(bundle, version, keyring, fingerprint, max_files, max_bytes):
    repo = Path('target/repository')
    report = json.loads(Path('target/document-core.cdx.json').read_text())
    if inventory(repo, version) != report:
        raise ValueError('SBOM differs from staging')
    primary = {p.relative_to(repo).as_posix(): p for p in repo.rglob('*') if p.suffix in ('.jar', '.pom')}
    hashes = ['md5', 'sha1', 'sha256', 'sha512']
    expected = {name + suffix for name in primary for suffix in ['', '.asc', *['.' + h for h in hashes]]}
    with ZipFile(bundle) as archive, TemporaryDirectory() as tmp:
        names = archive.namelist()
        size = sum(entry.file_size for entry in archive.infolist())
        stats = f'{len(names)} files, {size} uncompressed bytes, {bundle.stat().st_size} ZIP bytes'
        print(stats)
        if os.getenv('GITHUB_STEP_SUMMARY'):
            with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as summary:
                print('Central bundle:', stats, file=summary)
        if len(names) > max_files or max(size, bundle.stat().st_size) > max_bytes:
            raise ValueError('Exceeded configured Central allowance')
        if len(names) != len(expected) or set(names) != expected or not primary:
            raise ValueError('Unexpected Central bundle entries')
        sig = Path(tmp) / 'artifact.asc'
        for name, staged in primary.items():
            data = archive.read(name)
            if data != staged.read_bytes():
                raise ValueError('Staged content differs: ' + name)
            for h in hashes:
                if hashlib.new(h, data, usedforsecurity=False).hexdigest() != archive.read(name + '.' + h).decode():
                    raise ValueError('Checksum mismatch: ' + name)
            sig.write_bytes(archive.read(name + '.asc'))
            output = subprocess.run(['gpgv', '--keyring', str(keyring.resolve()), '--status-fd', '1',
                                     str(sig), str(staged)], check=True, capture_output=True, text=True).stdout
            if not any(line.startswith('[GNUPG:] VALIDSIG ') and fingerprint in (line.split()[2], line.split()[-1])
                       for line in output.splitlines()):
                raise ValueError('Unexpected signing key for ' + name)
        print(f'Checked {len(primary)} signatures and all staged artifacts')


if __name__ == '__main__':
    check_bundle(Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3]), os.environ['EXPECTED_FINGERPRINT'],
                 int(os.environ['MAX_FILES']), int(os.environ['MAX_BYTES']))
