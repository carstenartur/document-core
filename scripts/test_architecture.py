# SPDX-License-Identifier: MIT
import unittest
from unittest.mock import patch
from pathlib import Path
from architecture import ALLOWED, GROUP, bytecode, claim, compatible, services, visit


class ArchitectureTest(unittest.TestCase):
    def test_duplicates(self):
        for key in ('Page.class', ('META-INF/services/Input', 'Reader')):
            owners = {}
            claim(owners, key, 'core')
            with self.assertRaises(ValueError):
                claim(owners, key, 'desktop')

    def test_cycle(self):
        with self.assertRaises(ValueError):
            visit('core', {'core': ['svg'], 'svg': ['core']})

    def test_bytecode(self):
        jars = {'core': Path('core.jar'), 'desktop': Path('desktop.jar')}
        for target in ('java.desktop', 'java.net.http', 'desktop.jar', 'not found'):
            output = f'core.jar -> {target}\ndesktop.jar -> java.base\n'
            with patch('subprocess.check_output', return_value=output), self.assertRaises(ValueError):
                bytecode(jars)

    def test_api_change(self):
        old = 'print.Pcl5e public draw (Lprint/PwgRaster;)V'
        compatible(old, 'pcl5e.Pcl5e public draw (Lpwg/PwgRaster;)V')
        for change in ('pcl5e.Pcl5e public draw (I)V', 'pcl5e.Pcl5e protected draw (Lpwg/PwgRaster;)V', ''):
            with self.assertRaises(ValueError):
                compatible(old, change)

    def test_provider_change(self):
        prefix = GROUP.replace('/', '.')
        original = {('META-INF/services/' + prefix + spi, prefix + cls): module
                    for module, spi, cls in ALLOWED}
        services(original)
        with self.assertRaises(ValueError):
            services({**original, ('unexpected', 'provider'): 'pdf'})
        original.popitem()
        with self.assertRaises(ValueError):
            services(original)



if __name__ == '__main__':
    unittest.main()
