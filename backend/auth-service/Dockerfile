# syntax=docker/dockerfile:1
# auth-service image. Build context = backend/auth-service.
#   docker build -t ticketing/auth-service backend/auth-service
#
# Multi-stage: the JDK + Maven stage builds the jar; the final image has only a JRE.
#   Why: a much smaller image (no JDK, Maven or ~/.m2), and no compiler or build tools in production.

# ── 1. Build ─────────────────────────────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app

COPY pom.xml .
# Cache mount: ~/.m2 survives between builds, so dependencies download once, not on every code change.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

COPY src ./src
# Tests are skipped here: they need Docker (Testcontainers), which isn't available inside a build.
# They run in `mvn verify` locally / in CI (Phase 12) before an image is built.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests

# Split the fat jar into layers (dependencies change rarely, our code often). Each becomes its own
# image layer below, so a code change re-ships only the small application layer, not ~100 MB of libraries.
RUN java -Djarmode=tools -jar target/*.jar extract --layers --launcher --destination target/extracted

# ── 2. Run ───────────────────────────────────────────────────────────────────
FROM eclipse-temurin:25-jre-alpine

# Don't run as root: if the app is compromised, the attacker isn't root in the container.
RUN addgroup -S app && adduser -S app -G app
USER app
WORKDIR /app

# Least-changing layer first, so Docker's layer cache reuses as much as possible.
COPY --from=build /app/target/extracted/dependencies/ ./
COPY --from=build /app/target/extracted/spring-boot-loader/ ./
COPY --from=build /app/target/extracted/snapshot-dependencies/ ./
COPY --from=build /app/target/extracted/application/ ./

EXPOSE 8081
# MaxRAMPercentage: size the heap from the container's memory limit (the default of 25% wastes most of it).
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
