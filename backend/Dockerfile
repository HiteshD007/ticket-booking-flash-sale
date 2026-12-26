# syntax=docker/dockerfile:1
# One Dockerfile for all Java services. Build context = backend/.
#   docker build -t ticketing/main-service --build-arg SERVICE=main-service backend
#
# Multi-stage: the JDK + Maven stage builds the jars; the final image has only a JRE.
#   Why: a much smaller image, and no compiler or build tools in production.

# ── 1. Build ─────────────────────────────────────────────────────────────────
FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /app
COPY . .
# Builds every service at once, on purpose: this stage doesn't depend on SERVICE, so building five images runs it once.
# Cache mount: ~/.m2 survives between builds, so dependencies download once, not on every code change.
# Tests are skipped here: they need Docker (Testcontainers), which isn't available inside a build. CI runs them first.
#
# Then each fat jar is split into layers (dependencies change rarely, our code often). Each becomes its own image layer
# below, so a code change re-ships only the small application layer, not ~100 MB of libraries.
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
 && for s in *-service api-gateway; do \
      java -Djarmode=tools -jar $s/target/*.jar extract --layers --launcher --destination /out/$s || exit 1; \
    done

# ── 2. Run ───────────────────────────────────────────────────────────────────
FROM eclipse-temurin:25-jre-alpine

# Security fixes that came out after the base image was built.
RUN apk upgrade --no-cache

# Don't run as root: if the app is compromised, the attacker isn't root in the container.
RUN addgroup -S app && adduser -S app -G app
USER app
WORKDIR /app

# Down here, or the lines above would run again for each service.
ARG SERVICE
# Least-changing layer first. Docker compares contents, so a service whose code didn't change keeps its image.
COPY --from=build /out/${SERVICE}/dependencies/ ./
COPY --from=build /out/${SERVICE}/spring-boot-loader/ ./
COPY --from=build /out/${SERVICE}/snapshot-dependencies/ ./
COPY --from=build /out/${SERVICE}/application/ ./

# MaxRAMPercentage: size the heap from the container's memory limit (the default of 25% wastes most of it).
# inetaddr.ttl: Java remembers a name's address for 30 s; after a deployment that would be the old container.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Dsun.net.inetaddr.ttl=5", "org.springframework.boot.loader.launch.JarLauncher"]
