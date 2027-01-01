# Maven Central from source

The new workflow runs only on manual dispatch from main. A normal build, a PR,
a merge or a tag push cannot trigger this workflow. The default mode is verify.
No write token for Git is needed. Use Maven 3.9.x and the JDK used in CI.

Components in the workflow are root. Select root for the top-level POM.
The root reactor includes the parent, BOM and eleven libraries. The test fixtures stay private. Keep the existing distribution checks and GitHub Maven repository independent.

## Prepare a future release

1. Review the version, licenses, namespace and dependency versions in a PR.
   For a project already at a fixed version, prepare the next development
   SNAPSHOT first. Keep other release metadata and consumers in sync.
2. In a clean temporary clone enter the selected project directory. Rehearse
   the Maven Release Plugin rewrite using explicit versions, for example
   `mvn -B release:prepare -DdryRun=true -Dresume=false -DreleaseVersion=1.2.3 -DdevelopmentVersion=1.2.4-SNAPSHOT`.
   Inspect the .tag and .next files. Discard the rehearsal clone.
3. Only for an authorized release, repeat in a fresh clone without dryRun.
   The plugin creates local commits and a local tag. Pushes are disabled.
   Review the release commit separately from the next development commit.
   Use the protected branch review process. Tag the exact approved main
   commit before advancing main. Root tags use vVERSION, standalone modules
   use ARTIFACTID-VERSION. Never overwrite an existing tag. The default
   release:perform is a local installation. CI deploys the reviewed source
   directly, keeping signing credentials out of release:prepare.
4. Configure the release environment with required reviewers and restrict
   deployments to main. Provide CENTRAL_USERNAME and CENTRAL_PASSWORD from
   a Central Portal token, MAVEN_GPG_KEY (armored private key),
   MAVEN_GPG_PASSPHRASE and optionally MAVEN_GPG_FINGERPRINT. Publish the
   matching public key first. Environment secrets override repository secrets.
5. Run **Maven Central from source** in verify mode. For staging select stage
   and type the exact tag at main HEAD. The isolated build must resolve all
   prerequisites from Maven Central, including any pinned Document Core BOM.
   If a dependency is missing, publish it first and update the pin in a PR.
   The distribution profile attaches sources and Javadoc. The maven-central
   profile enforces release versions, signs with the Maven GPG BC signer and
   disables uploads by default. Only the stage step opts into upload.
6. Review the validated deployment in the Central Portal before publishing
   or dropping it. Check the coordinates before retrying a failed operation.
   Advance the development version separately after staging.
