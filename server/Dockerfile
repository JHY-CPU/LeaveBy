# syntax=docker/dockerfile:1
#
# Build from the repository root (the build needs the Gradle wrapper, catalog and server sources):
#
#   docker build -f server/Dockerfile -t ai-daily-server .
#   docker run --rm -p 8080:8080 --env-file server/.env -t ai-daily-server
#
# Only :server is built (a minimal settings/build pair replaces the Android root build), so no
# Android SDK is required in the image. The runtime stage runs as a non-root user and contains
# only the JRE, the installDist output and logback configuration.

FROM eclipse-temurin:21-jdk AS build

WORKDIR /workspace

# Wrapper + version catalog (catalog is loaded automatically from gradle/libs.versions.toml).
COPY gradlew gradlew.bat ./
COPY gradle/ ./gradle/

# Server sources and build script.
COPY server/build.gradle.kts ./server/
COPY server/src ./server/src

# Docker-only minimal root build: replaces the Android multi-module build in the image only.
COPY server/docker/settings.gradle.kts ./settings.gradle.kts
COPY server/docker/build.gradle.kts ./build.gradle.kts

RUN chmod +x gradlew \
    && ./gradlew :server:installDist --no-daemon --console=plain

FROM eclipse-temurin:21-jre

RUN groupadd --system app \
    && useradd --system --gid app --uid 10001 --create-home --shell /usr/sbin/nologin app

WORKDIR /app
COPY --from=build /workspace/server/build/install/server/ ./

ENV HOST=0.0.0.0 \
    PORT=8080 \
    LOG_LEVEL=INFO

EXPOSE 8080
USER app

ENTRYPOINT ["/app/bin/server"]
