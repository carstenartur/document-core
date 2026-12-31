# Code metrics

The [Document Core workflow](../.github/workflows/ci.yml) measures the production
libraries together. The README badges use the last published results on the
[metrics branch](https://github.com/carstenartur/document-core/tree/metrics).
[summary.json](https://github.com/carstenartur/document-core/blob/metrics/summary.json)
records the measured commit, project version and raw counts.
Check the build badge separately, since a failed build can leave earlier
measurements in place.

## Reproduce the numbers

Run from the repository root with JDK 21, Maven 3.9 and Python 3.

```sh
python3 scripts/test_metrics.py
mvn -B -ntp -Pquality clean verify
python3 scripts/metrics.py
```

Open `document-tests/target/site/jacoco-aggregate/index.html` to investigate
individual classes. The script validates the reports before writing
`target/metrics/summary.json` and five Shields endpoint files. Local runs
leave the commit field empty unless `GITHUB_SHA` is set.

| Badge | Calculation | Source |
| --- | --- | --- |
| Lines | Covered executable lines divided by all executable lines | JaCoCo aggregate `LINE` counter |
| Branches | Covered branches divided by all branches | JaCoCo aggregate `BRANCH` counter |
| Tests | Passing JUnit cases with skips shown separately | Surefire `target/surefire-reports/TEST-*.xml` in each tested module |
| CPD groups | Groups of matching Java fragments of at least 50 tokens across all production sources | PMD `target/cpd.xml` in the reactor root |
| SpotBugs | Findings across the compiled production classes, maximum effort and low priority threshold | Each library's `target/spotbugsXml.xml` |

The `document-tests` module runs integration tests against the same libraries
as the module-local unit tests. JaCoCo combines both sets of execution data
before counting lines and branches, so a line reached by both counts once.
The test module uses `provided` dependencies to include each library's classes
in the aggregate report. Test classes, example applications, browser checks
and Python tests do not contribute to coverage or the JUnit count.

## Verification thresholds

CI runs `scripts/metrics.py` after the Maven quality build. It requires at
least 80% aggregate **line coverage** and 80% aggregate **branch coverage**
using the raw counts before rounding. Each production library contributes
to both totals. SpotBugs findings and any CPD group fail verification.
Inspect the XML reports in the workflow's `code-quality` artifact for details.

A group can contain several occurrences, and groups can overlap. Compare
the source fragments in the XML before choosing a refactoring.
