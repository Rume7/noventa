# syntax=docker/dockerfile:1

FROM eclipse-temurin:25-jdk AS build
WORKDIR /app

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -q -DskipTests dependency:resolve

COPY src src
RUN ./mvnw -B -q -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app

RUN mkdir -p /app/data
COPY --from=build /app/target/noventa.jar /app/noventa.jar

ENV PORT=4173
ENV EVENTS_DB=/app/data/events.sqlite

EXPOSE 4173
ENTRYPOINT ["java", "-jar", "/app/noventa.jar"]
