#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Generate public badge data from a complete, clean Maven quality build."""
import json
import os
import xml.etree.ElementTree as ET

from architecture import EDGES, ROOT, VERSION, check


def coverage(report, modules):
    groups = report.findall('group')
    check(sorted(g.get('name') for g in groups) == sorted(modules),
          'JaCoCo must report each production library exactly once')
    check(report.find('sessioninfo') is not None, 'No JaCoCo execution data')
    for group in groups:
        check(group.find('package/class') is not None, f"Empty JaCoCo group {group.get('name')}")
    result = {}
    for kind in ('LINE', 'BRANCH'):
        # Use the aggregate counters. A simple mean would overweight small modules.
        counter = report.find(f"counter[@type='{kind}']")
        check(counter is not None, f'Missing JaCoCo {kind} counter')
        covered, missed = int(counter.attrib['covered']), int(counter.attrib['missed'])
        check(covered >= 0 and missed >= 0 and covered + missed, f'Invalid JaCoCo {kind} counts')
        result[kind] = dict(covered=covered, total=covered + missed)
    return result


def test_results(root, modules):
    passed = skipped = 0
    for name in (*modules, 'document-tests'):
        sources = root / name / 'src/test/java'
        target = root / name / 'target'
        if not sources.exists():
            continue
        reports = list((target / 'surefire-reports').glob('TEST-*.xml'))
        expected = {'TEST-' + '.'.join(p.relative_to(sources).with_suffix('').parts) + '.xml'
                    for p in sources.rglob('*Test.java')}
        missing = expected - {report.name for report in reports}
        check(reports and not missing, f'Incomplete Surefire reports in {name}: {sorted(missing)}')
        check((target / 'jacoco.exec').stat().st_size, f'Empty JaCoCo data for {name}')
        for path in reports:
            suite = ET.parse(path).getroot()
            tests = int(suite.attrib['tests'])
            skip = int(suite.attrib['skipped'])
            check(tests == len(suite.findall('testcase')) and 0 <= skip <= tests,
                  f'Inconsistent test counts in {path}')
            check(int(suite.attrib['errors']) == int(suite.attrib['failures']) == 0,
                  f'Unsuccessful tests in {path}')
            passed += tests - skip
            skipped += skip
    check(passed, 'No passing tests')
    return dict(passed=passed, skipped=skipped)


def duplication(root, modules):
    report = ET.parse(root / 'target/cpd.xml')
    sources = {path.resolve() for name in modules
               for path in (root / name / 'src/main/java').rglob('*.java')}
    scanned = {(root / item.attrib['path']).resolve() for item in report.findall('{*}file')}
    check(scanned and sources == scanned and report.find('{*}error') is None,
          f'Incomplete CPD scan, check {sorted(sources ^ scanned)}')
    return dict(groups=len(report.findall('{*}duplication')), files=len(scanned))


def spotbugs(target):
    report = ET.parse(target / 'spotbugsXml.xml')
    errors = report.find('Errors')
    check(errors is not None and errors.get('errors') == errors.get('missingClasses') == '0',
          f'SpotBugs analysis errors in {target}')
    classes = target / 'classes'
    expected = {'.'.join(path.relative_to(classes).with_suffix('').parts)
                for path in classes.rglob('*.class')}
    scanned = {item.attrib['class'] for item in report.findall('.//ClassStats')}
    check(scanned and scanned == expected, f'Incomplete SpotBugs scan in {target}')
    findings = len(report.findall('BugInstance'))
    check(report.find('FindBugsSummary').get('total_bugs') == str(findings),
          f'Inconsistent SpotBugs results in {target}')
    return findings


def collect(root):
    modules = ['document-' + key for key in EDGES]
    report = ET.parse(root / 'document-tests/target/site/jacoco-aggregate/jacoco.xml')
    return dict(version=VERSION, commit=os.getenv('GITHUB_SHA'), modules=len(modules),
                coverage=coverage(report, modules), tests=test_results(root, modules),
                cpd=duplication(root, modules),
                spotbugs=sum(spotbugs(root / name / 'target') for name in modules))


def check_quality(summary):
    # Compare exact aggregate counters. Badge rounding can turn 79.99% into 80.0%.
    for kind in ('LINE', 'BRANCH'):
        counts = summary['coverage'][kind]
        check(100 * counts['covered'] >= 80 * counts['total'],
              f"JaCoCo {kind} coverage below 80% ({counts['covered']}/{counts['total']})")
    check(summary['cpd']['groups'] == 0, 'CPD found duplicate production code. See target/cpd.xml')


def write_badges(output, summary):
    output.mkdir(parents=True, exist_ok=True)

    def write(name, data):
        (output / (name + '.json')).write_text(json.dumps(data, indent=2) + '\n', encoding='utf-8')

    def badge(name, label, value, color):
        write(name, dict(schemaVersion=1, label=label, message=str(value), color=color))

    write('summary', summary)
    for name, kind in [('lines', 'LINE'), ('branches', 'BRANCH')]:
        counts = summary['coverage'][kind]
        badge(name, name, f"{counts['covered'] / counts['total']:.1%}", 'blue')
    tests = summary['tests']
    message = f"{tests['passed']} passed"
    if tests['skipped']:
        message += f", {tests['skipped']} skipped"
    badge('tests', 'tests', message, 'brightgreen' if not tests['skipped'] else 'blue')
    for name, label, count in [('cpd', 'CPD groups', summary['cpd']['groups']),
                               ('spotbugs', 'SpotBugs', summary['spotbugs'])]:
        badge(name, label, count, 'orange' if count else 'brightgreen')


if __name__ == '__main__':
    data = collect(ROOT)
    write_badges(ROOT / 'target/metrics', data)
    print(json.dumps(data, indent=2))
    check_quality(data)
