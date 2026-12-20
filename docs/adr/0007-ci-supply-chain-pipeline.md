# 0007. Staged CI with a signed, verified image promotion on `main`

- Status: Accepted
- Date: 2026-12-20

## Context

CI ran two jobs that picked test classes by name (`-Dtest=EventValidatorTest`, `-Dtest=EventServerTest`). A new test class was skipped unless someone remembered to add it. Nothing checked formatting, architecture rules, coverage, dependencies, licenses, or secrets, and no image was built or published.

The target flow is: policy checks; build, dependency audit, and static analysis in parallel; integration and contract tests; a merge gate; then, on `main` only, package, scan, SBOM, sign, and promote.

Some parts of that flow do not fit this service yet:

- **Testcontainers.** The only dependency is an embedded SQLite file, so there is no external service to start.
- **Pact.** There is no consumer contract and no Pact broker.
- **Signing before publishing.** Cosign signs an image by its digest in a registry, so the image has to be pushed before it can be signed.

## Decision

- **Tests split by suffix.** Surefire runs `*Test` (unit and ArchUnit). Failsafe runs `*IT`, which start the server. `EventServerTest` and `ApiDocsServerTest` became `EventServerIT` and `ApiDocsServerIT`. `./mvnw verify` runs everything CI runs.
- **Contract.** `docs/openapi.json` is the committed API contract. `ApiDocsServerIT` fails when the generated spec differs. CI also runs `HttpCheck` against the packaged jar. These replace Pact and Testcontainers until there is a consumer or an external dependency.
- **Quality floors.** google-java-format (Spotless) is checked in `verify`. JaCoCo fails the build below 59% line and 49% branch coverage, the coverage when this was introduced. Raise the floor as tests are added; never lower it.
- **Supply chain.**
  - Third-party actions are pinned by commit SHA.
  - The Maven distribution is pinned by SHA-256.
  - The base images are pinned by digest.
  - The image build installs `unzip` so the Maven wrapper downloads the zip that checksum covers. The Temurin image has no `unzip`, and without it the wrapper fetches a `.tar.gz` and the pin fails.
  - Dependabot updates all three.
- **Security scans.**
  - CodeQL (`security-extended`) runs on Java and on the workflows, and Gitleaks scans the full history.
  - Dependency review fails a pull request that adds a dependency with a high or critical CVE, or a license outside the allowlist (Apache, MIT, BSD, EPL, ISC, CC0, Unlicense). Logback (`logback-classic`, `logback-core`) is excepted because it is dual-licensed EPL-2.0 OR LGPL-2.1 and is used under EPL. `jakarta.xml.bind-api` is excepted because GitHub reports BSD-3-Clause plus a ScanCode export-compliance marker.
  - The resolved Maven graph is submitted, so Dependabot alerts cover transitive dependencies.
- **Image path on `main`.**
  1. Push to GHCR as `sha-<commit>`.
  2. In parallel: Trivy fails on CRITICAL vulnerabilities (HIGH is reported to code scanning); CycloneDX SBOMs are produced for the app (Maven) and the image (Syft), and the image SBOM is attested; Cosign signs keyless and GitHub build provenance is attested.
  3. Promote: verify the signature (identity: this workflow on `main`) and both attestations, then tag the same digest `main`. Nothing is rebuilt.
- **Concurrency.** Pull request runs cancel older runs of the same branch. `main` runs never cancel, so a promotion is never cut off midway.
- **Release workflow.** The tag workflow runs `./mvnw verify` instead of picking test classes by name.

## Consequences

- A new test is picked up automatically by its suffix.
- An API change is visible in review as a diff to `docs/openapi.json`.
- The `main` tag always points at an image that was scanned, documented, signed, and verified. `sha-<commit>` tags that failed a check stay unpromoted.
- CI takes longer: CodeQL and dependency review add a few minutes to each pull request.
- Spotless reformatted a few existing lines when it was introduced.
- `.mvn/jvm.config` opens `jdk.compiler` packages for google-java-format on Java 25.
- The GHCR package is private until its visibility is changed in the package settings.
- The `main` gate only holds if `main` is branch-protected with these checks required.
- CodeQL and Gitleaks overlap with GitHub's own secret scanning, which stays on. Semgrep was left out because it mostly duplicates CodeQL here.
- Reversal: each stage is a separate job. Remove the job and, for the image path, its entry in `promote.needs`.
