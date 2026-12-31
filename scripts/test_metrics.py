# SPDX-License-Identifier: MIT
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

import metrics


class MetricsTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.target = self.root / 'target'
        self.target.mkdir()

    def test_badges_use_combined_counts_and_preserve_skips(self):
        report = ET.fromstring("""
            <report>
              <sessioninfo/>
              <group name="core"><package><class/></package></group>
              <group name="pdf"><package><class/></package></group>
              <counter type="LINE" covered="9" missed="1"/>
              <counter type="BRANCH" covered="2" missed="1"/>
            </report>""")
        summary = dict(coverage=metrics.coverage(report, ['core', 'pdf']),
                       tests=dict(passed=5, skipped=1), cpd=dict(groups=2), spotbugs=0)
        metrics.write_badges(self.target, summary)
        for key, message in [('lines', '90.0%'), ('branches', '66.7%'),
                             ('tests', '5 passed, 1 skipped'), ('cpd', '2'), ('spotbugs', '0')]:
            badge = json.loads((self.target / (key + '.json')).read_text(encoding='utf-8'))
            self.assertEqual(1, badge['schemaVersion'])
            self.assertEqual(message, badge['message'])
        with self.assertRaisesRegex(ValueError, 'each production library'):
            metrics.coverage(report, ['core', 'pdf', 'svg'])

    def test_quality_uses_exact_aggregate_counters_before_rounding(self):
        for kind in ('LINE', 'BRANCH'):
            counts = {key: dict(covered=8000, total=10000) for key in ('LINE', 'BRANCH')}
            summary = dict(coverage=counts, cpd=dict(groups=0))
            metrics.check_quality(summary)
            counts[kind]['covered'] -= 1
            with self.assertRaisesRegex(ValueError, kind):
                metrics.check_quality(summary)
            counts[kind]['covered'] += 1
            summary['cpd']['groups'] = 1
            with self.assertRaisesRegex(ValueError, 'CPD'):
                metrics.check_quality(summary)

    def test_cpd_requires_all_sources_even_for_zero_duplicates(self):
        sources = self.root / 'core/src/main/java'
        sources.mkdir(parents=True)
        (sources / 'Page.java').touch()
        (self.target / 'cpd.xml').write_text(
            '<pmd-cpd xmlns="https://pmd-code.org/schema/cpd-report">'
            '<file path="core/src/main/java/Page.java"/></pmd-cpd>', encoding='utf-8')
        self.assertEqual(0, metrics.duplication(self.root, ['core'])['groups'])
        (sources / 'Canvas.java').touch()
        with self.assertRaisesRegex(ValueError, 'CPD'):
            metrics.duplication(self.root, ['core'])

    def test_spotbugs_rejects_missing_classes(self):
        (self.target / 'spotbugsXml.xml').write_text(
            '<BugCollection><Errors errors="0" missingClasses="1"/></BugCollection>', encoding='utf-8')
        with self.assertRaisesRegex(ValueError, 'SpotBugs'):
            metrics.spotbugs(self.target)

    def test_surefire_rejects_missing_suite(self):
        sources = self.root / 'core/src/test/java'
        sources.mkdir(parents=True)
        (sources / 'PageTest.java').touch()
        with self.assertRaisesRegex(ValueError, 'PageTest'):
            metrics.test_results(self.root, ['core'])


if __name__ == '__main__':
    unittest.main()
