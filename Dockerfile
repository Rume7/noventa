# syntax=docker/dockerfile:1

# Base images are pinned by digest; Dependabot proposes updates.
FROM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
WORKDIR /app

# The wrapper checksum is for the Maven zip. Without unzip, mvnw downloads the
# tar.gz instead and the SHA-256 check fails.
RUN apt-get update \
  && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends unzip \
  && rm -rf /var/lib/apt/lists/*

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -q -DskipTests dependency:resolve

COPY src src
RUN ./mvnw -B -q -DskipTests package \
  && java -Djarmode=tools -jar target/noventa.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
WORKDIR /app

RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin noventa \
  && mkdir -p /app/data \
  && chown noventa /app/data

# Least-changing layers first, so a code change only rebuilds the last one.
COPY --from=build /app/extracted/dependencies/ ./
COPY --from=build /app/extracted/spring-boot-loader/ ./
COPY --from=build /app/extracted/snapshot-dependencies/ ./
COPY --from=build /app/extracted/application/ ./

ENV PORT=4173
ENV EVENTS_DB=/app/data/events.sqlite

USER noventa
# 4173 is the API; 9464 serves health probes and Prometheus metrics and must stay private.
EXPOSE 4173 9464
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/noventa.jar"]
