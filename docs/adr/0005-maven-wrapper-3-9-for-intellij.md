# 0005. Keep the Maven wrapper on 3.9.x

- Status: Accepted
- Date: 2026-12-19

## Context

A Dependabot pull request moved the Maven wrapper from 3.9.9 to 3.10.3. Command-line builds kept working. IntelliJ IDEA 2025.3, which uses the wrapper's Maven to import the project, began failing every import with:

```text
Guice/MissingImplementation: No implementation for ArtifactHandlerManager was bound.
```

The failed import left the IDE with no dependencies on the classpath. That caused:

- red Spring and Jakarta imports
- `package jakarta.servlet.http does not exist` on build
- `ClassNotFoundException: noventa.NoventaApplication` on run

## Decision

- Pin `.mvn/wrapper/maven-wrapper.properties` to Maven 3.9.16, the latest 3.9 release.
- Configure Dependabot to ignore `org.apache.maven:apache-maven` versions `>= 3.10`.

## Consequences

- IntelliJ imports the project, and developers can build and run from the IDE.
- CI, Docker, and local command-line builds use the same Maven version as the IDE.
- 3.9.x bug-fix releases still arrive through Dependabot. 3.10 features are not used.
- Revisit when IntelliJ supports Maven 3.10. To revisit: remove the Dependabot ignore rule, bump the wrapper, and confirm that **Reload All Maven Projects** succeeds before merging.
