# SPDX-License-Identifier: MIT
from pathlib import Path
from unittest import TestCase
from unittest.mock import patch

import stage
from release_check import versions


class ReleaseTest(TestCase):
    def test_numeric_version_increment(self):
        for value, expected in [('0.1.0-alpha.9', '0.1.0-alpha.10'),
                                ('1.2.3-rc.2', '1.2.3-rc.3'), ('1.2.9', '1.2.10')]:
            self.assertEqual((value, expected + '-SNAPSHOT'), versions(value + '-SNAPSHOT'))

    def test_release_and_unsupported_versions_cannot_be_prepared(self):
        for value in ('0.1.0', 'latest-SNAPSHOT', '0.1.0-rc-SNAPSHOT', '1.0.0-SNAPSHOT-SNAPSHOT'):
            with self.assertRaises(ValueError):
                versions(value)

    def test_staging_is_release_only_by_default(self):
        with patch.object(stage, 'VERSION', '0.1.0-alpha.4-SNAPSHOT'), patch.object(stage, 'architecture') as run:
            with self.assertRaises(ValueError):
                stage.stage(Path('.'))
            run.assert_not_called()
