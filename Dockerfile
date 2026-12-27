# platform-core: a GraalVM native image on a small Linux base, unprivileged, with a health check.
#
# Base images are pinned by digest, so a build next month is the build of today. To move to a newer one, on purpose:
#   docker buildx imagetools inspect ghcr.io/graalvm/native-image-community:25   (and the others), then change the digest.

# Stage 1: build the Linux native binary with GraalVM
FROM ghcr.io/graalvm/native-image-community:25@sha256:0d936f32bb8acb5bc60c41b33e05f064d7a6aaf36b726538296c54949bd4a3c0 AS builder
WORKDIR /app

# Maven is a Java program: take it from the pinned Maven image instead of downloading a tarball that nothing verifies.
COPY --from=maven:3.9-eclipse-temurin-25@sha256:93b8a14ea2f412782e4e842651273b4d903e35cc496284f178fbbe2d67d00976 /usr/share/maven /opt/maven
ENV MAVEN_HOME=/opt/maven
ENV PATH=/opt/maven/bin:${PATH}

COPY pom.xml .
COPY src ./src
# A native image decides which beans exist while it is built: without these the trace exporter is left out.
# The addresses are placeholders; OTLP_TRACES_ENDPOINT and the two OIDC_ addresses are read again when the
# container starts. Without them here the token decoder is left out, or the build fails.
# The Maven cache is a BuildKit cache mount: dependencies are not downloaded again on every build.
RUN --mount=type=cache,target=/root/.m2 \
    TRACING_EXPORT_ENABLED=true OTLP_TRACES_ENDPOINT=http://build.invalid:4318/v1/traces \
    OIDC_ISSUER_URI=http://build.invalid/realms/build OIDC_JWKS_URI=http://build.invalid/certs \
    mvn -B -Pnative native:compile -DskipTests

# Stage 2: runtime image
FROM oraclelinux:9-slim@sha256:4ac8fed5b0ea2aa5c23abf70b22eb49adadaa13cf3d557365e476b6403a48e37
LABEL org.opencontainers.image.title="platform-core-service" \
      org.opencontainers.image.source="https://github.com/brewflocktechnologies-ui/platform-core"
WORKDIR /app
COPY --from=builder /app/target/platform-core-service /app/platform-core-service
# Run as an unprivileged user
USER 1001:1001
EXPOSE 8080 9095
# Ready to take traffic (the same endpoint the gateway checks). bash's /dev/tcp: no curl needed, nothing extra installed.
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${PORT:-8080} && printf 'GET /actuator/health/readiness HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]
ENTRYPOINT ["/app/platform-core-service"]
