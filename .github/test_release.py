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


if __name__ == '__main__':
    unittest.main()
