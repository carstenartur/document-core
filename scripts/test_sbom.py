# SPDX-License-Identifier: MIT
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from architecture import EDGES, ROOT, VERSION
from sbom import GROUP, inventory


class InventoryTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name)
        for part in ('parent', 'bom', *EDGES):
            module = ROOT if part == 'parent' else ROOT / ('document-' + part)
            self.stage(part, 'pom', (module / 'pom.xml').read_bytes())
            if part in EDGES:
                self.stage(part, 'jar', part.encode('ascii'))

    def artifact(self, part, suffix):
        name = 'document-' + part
        return self.repo / GROUP.replace('.', '/') / name / VERSION / f'{name}-{VERSION}.{suffix}'

    def stage(self, part, suffix, data):
        file = self.artifact(part, suffix)
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_bytes(data)
        file.with_name(file.name + '.sha256').write_text(hashlib.sha256(data).hexdigest(), encoding='ascii')

    def test_artifacts_match_the_direct_runtime_graph(self):
        report = inventory(self.repo)
        self.assertEqual('1.6', report['specVersion'])
        self.assertEqual(report, inventory(self.repo))
        refs = {part: f'pkg:maven/{GROUP}/document-{part}@{VERSION}' for part in EDGES}
        components = {item['bom-ref']: item for item in report['components']}
        self.assertEqual(set(refs.values()), set(components))
        for part, ref in refs.items():
            item = components[ref]
            self.assertEqual(ref, item['purl'])
            self.assertEqual('MIT', item['licenses'][0]['license']['id'])
            self.assertEqual([dict(alg='SHA-256', content=hashlib.sha256(part.encode('ascii')).hexdigest())],
                             item['hashes'])
        graph = {edge['ref']: edge['dependsOn'] for edge in report['dependencies']}
        self.assertEqual({refs[part]: [refs[d] for d in deps] for part, deps in EDGES.items()}, graph)
        metadata = {p['name']: p['value'] for p in report['metadata']['properties']}
        for part in ('parent', 'bom'):
            key = f'{GROUP}:document-{part}'
            self.assertTrue(metadata[key + ':purl'].endswith('?type=pom'))
            self.assertEqual(hashlib.sha256(self.artifact(part, 'pom').read_bytes()).hexdigest(),
                             metadata[key + ':sha256'])

    def test_mismatch_and_missing_binary(self):
        jar = self.artifact('svg', 'jar')
        jar.write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError, 'checksum mismatch'):
            inventory(self.repo)
        jar.unlink()
        with self.assertRaises(FileNotFoundError):
            inventory(self.repo)

    def test_unexpected_dependency_even_with_matching_checksum(self):
        pom = self.artifact('ipp', 'pom').read_bytes()
        self.stage('ipp', 'pom', pom.replace(b'document-pwg', b'document-pcl'))
        with self.assertRaisesRegex(ValueError, 'Unexpected dependencies'):
            inventory(self.repo)

    def test_stale_bom(self):
        pom = self.artifact('bom', 'pom').read_bytes()
        self.stage('bom', 'pom', pom.replace(b'${project.version}', b'0.0.1'))
        with self.assertRaisesRegex(ValueError, 'Unexpected dependencies'):
            inventory(self.repo)


if __name__ == '__main__':
    unittest.main()
