# 0003. Spring Boot 4.1 on Java 25

- Status: Accepted
- Date: 2026-12-19

## Context

The original server used the JDK's built-in HTTP server with hand-written wiring. Adding health checks, metrics, configuration, and graceful shutdown on that base would mean rebuilding what Spring Boot already provides. The team already knows Spring.

Java 25 is the current LTS release, and Temurin 25 is installed for development. Spring Boot 4.1 (Spring Framework 7, Tomcat 11, Jakarta EE 11) is the current line and supports Java 25. The latest patch release, 4.1.4, is used.

## Decision

- Spring Boot 4.1.4 parent, Java 25 (`java.version` 25), Temurin in CI and in the Docker images.
- Boot 4's split starters: `spring-boot-starter-webmvc` and `spring-boot-starter-jdbc`, plus their `-test` counterparts.
- Configuration in `application.yaml`, with `PORT` and `EVENTS_DB` as environment overrides.
- An executable jar (`noventa.jar`), run in an `eclipse-temurin:25-jre` image.

## Consequences

- Actuator, Micrometer, and Flyway become one dependency each when they are needed.
- Boot 4 moved packages: for example, `ServletWebServerApplicationContext` now lives in `org.springframework.boot.web.server.servlet.context`. Many Boot 3 examples online no longer compile as written.
- Startup is slower and the jar larger than the plain-JDK server. Neither matters at this scale.
- Java 24+ warns about native code, and `sqlite-jdbc` loads native code. Native access is enabled in the jar manifest (`Enable-Native-Access: ALL-UNNAMED`), in Surefire, and in the IDE run configuration.
- Upgrade path: follow Boot patch releases through Dependabot. Treat a Boot minor or major upgrade as its own pull request, run against the full test suite.
