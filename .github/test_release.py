# SPDX-License-Identifier: MIT
"""Offline tests. Never contact an external service or use release credentials."""
import json
from pathlib import Path
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

import central
import prepare


@patch("builtins.print", new=lambda *args, **kwargs: None)
class ReleaseTest(unittest.TestCase):
    def test_project_versions(self):
        version = ET.parse('pom.xml').findtext('{*}version')
        prepare.check(version)
        prepare.coordinates(version.removesuffix('-SNAPSHOT'))
        self.assertEqual('software', json.loads(Path('.zenodo.json').read_text())['upload_type'])

    def test_patch_increment(self):
        self.assertEqual(('0.1.9-SNAPSHOT', '0.1.10-SNAPSHOT'), prepare.coordinates('0.1.9'))
        for invalid in ['v0.1.0', '0.1.0-alpha.6', '01.2.3', '1.2.3-SNAPSHOT', '1.0.0\n', '1.2']:
            with self.assertRaises(ValueError):
                prepare.coordinates(invalid)

    @patch('central.time.sleep')
    @patch('central.portal')
    def test_single_upload_and_wait_for_publication(self, portal, sleep):
        deployment = '12345678-1234-1234-1234-123456789abc'
        portal.side_effect = [deployment, '{"deploymentState":"VALIDATED"}',
                              '{"deploymentState":"PUBLISHING"}', '{"deploymentState":"PUBLISHED"}']
        central.publish('test.zip', '1.2.3')
        self.assertEqual(4, portal.call_count)
        self.assertEqual('upload?publishingType=AUTOMATIC&name=Document+Core+1.2.3',
                         portal.call_args_list[0].args[0])
        for call in portal.call_args_list[1:]:
            self.assertEqual(('status?id=' + deployment,), call.args)

    @patch('central.time.sleep')
    @patch('central.portal')
    def test_validation_failure_stops_publication(self, portal, sleep):
        portal.side_effect = ['12345678-1234-1234-1234-123456789abc', '{"deploymentState":"FAILED"}']
        with self.assertRaises(ValueError):
            central.publish('test.zip', '1.2.3')
        self.assertEqual(2, portal.call_count)


    def test_release_notes(self):
        from notes import notes
        changes = '## 1.0.0\n\n- Good\n\n## 0.9.9\n- Old'
        self.assertEqual('- Good', notes('1.0.0', changes))
        for bad in ['', '## 1.0.0\n', changes + '\n' + changes]:
            with self.assertRaises(ValueError):
                notes('1.0.0', bad)

    def test_consumer_versions_survive_next_snapshot(self):
        import tempfile
        import shutil
        from contextlib import chdir
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name in ['README.md', 'MIGRATION.md', 'examples/external-writer/pom.xml',
                         'CHANGELOG.md', 'CITATION.cff', '.zenodo.json']:
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(name, root / name)
            with chdir(root):
                version = '2.3.4'
                readme = Path('README.md')
                readme.write_text('The next target is **2.3.4**.\n<artifactId>document-bom</artifactId><version>1.0.0</version>')
                Path('CHANGELOG.md').write_text('# Log\n\n## Unreleased\n- Stable')
                prepare.documentation(version, '2.3.5-SNAPSHOT', root / 'next')
                self.assertIn('This release is **2.3.4**', readme.read_text())
                self.assertIn('**2.3.5**', Path('next/README.md').read_text())
                self.assertIn('<version>2.3.4</version>', Path('next/README.md').read_text())
                self.assertIn('2.3.4', Path('next/examples/external-writer/pom.xml').read_text())
                self.assertEqual(version, json.loads(Path('.zenodo.json').read_text())['version'])
                self.assertNotIn('version', json.loads(Path('next/.zenodo.json').read_text()))


if __name__ == '__main__':
    unittest.main()
