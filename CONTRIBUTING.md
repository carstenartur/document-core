# Contributing to Document Core

Start with the [module map](README.md#choose-modules). A new output format
can live in a separate JAR, as the [example writer](examples/external-writer/README.md)
demonstrates. Report parser or interpreter issues to [AFP](https://github.com/carstenartur/afp/issues)
or [JavaPostScript](https://github.com/carstenartur/JavaPostScript/issues).
Report [security concerns privately](SECURITY.md).

## Develop and verify

1. Branch from `main`. Reproduce the behavior with a small synthetic page or
   provider in [document-tests](document-tests/src/test/java). Include failure
   cases such as an exhausted budget or an aborted page.
2. Keep the base module compatible with `java.base`. Preserve the callback
   lifetime of borrowed pages and buffers. Declare any provider effects and
   document changes to public APIs in the [migration guide](MIGRATION.md).
3. From the repository root, run these checks with JDK 21, Maven 3.9 and Python 3.

   ```sh
   python3 -m unittest discover -s scripts
   mvn -B -ntp -Pquality clean verify
   python3 scripts/architecture.py
   python3 scripts/metrics.py
   ```

4. For portable API changes, install the reactor locally with `mvn -B install`
   and exercise the independent writer on the JVM and both
   [browser targets](examples/external-writer/README.md#browser-targets).
   Explain intentional changes to the module graph, public signatures or
   service entries. Keep the historical API baseline intact.
5. In the pull request, list the observed results, limitations and any
   skipped checks. Cite the public specification section for format changes.

Contribute only material you can license under [MIT](LICENSE). Record the
origin and generation steps of test assets. Keep customer documents, licensed
fonts and copied vendor code out of the repository. See [source history](PROVENANCE.md).

## Dependency updates

The [Dependabot example](.github/dependabot.yml.example) is inactive. A maintainer
can rename it to `.github/dependabot.yml` after reviewing the CI budget.
It groups minor and patch version updates weekly, with a seven-day cooldown
and at most one open version update per ecosystem. Review major upgrades
separately. Check Maven compatibility and full action commit pins before merging.

## Repository metadata

A maintainer can review [the About settings](scripts/set-about.sh) and run
`bash scripts/set-about.sh` from an authenticated GitHub CLI session to
update the description and add topics. Existing unrelated topics remain.
This command runs separately from verification and publication.
