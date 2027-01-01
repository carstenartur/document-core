# SPDX-License-Identifier: MIT
"""Validate against byte-pinned official CycloneDX and SPDX schemas, offline."""
import hashlib
import json
from pathlib import Path
import sys
from jsonschema import Draft7Validator
from referencing import Registry, Resource
from referencing.jsonschema import DRAFT7

def schema(filename, digest):
    data = Path(filename).read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'Unexpected schema contents: {filename}')
    return json.loads(data)

bom = schema(sys.argv[1], '1ebcb88a2c845ecb6ff7bee7aeabdff9422cb0347f3d6875b241bd444b7e098f')
spdx = schema(sys.argv[2], '33863a360fc4d348e183d89c1ca7aa0877f481e7eb55be2d4102a30386188a10')
registry = Registry().with_resource(spdx['$id'], Resource.from_contents(spdx, default_specification=DRAFT7))
report = json.loads(Path(sys.argv[3]).read_text())
Draft7Validator(bom, registry=registry).validate(report)
if report.get('specVersion') != '1.6':
    raise ValueError('Expected CycloneDX 1.6')
print('CycloneDX 1.6 schema validation passed')
