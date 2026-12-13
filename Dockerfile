# Stage 1: build the Linux native binary with GraalVM
FROM ghcr.io/graalvm/native-image-community:25 AS builder
WORKDIR /app

RUN microdnf install -y tar gzip findutils \
 && curl -fsSL https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.tar.gz | tar xz -C /opt \
 && ln -s /opt/apache-maven-3.9.9/bin/mvn /usr/local/bin/mvn

COPY pom.xml .
COPY src ./src
# A native image decides which beans exist while it is built: without these the trace exporter is left out.
# The address is a placeholder; OTLP_TRACES_ENDPOINT is read again when the container starts.
RUN TRACING_EXPORT_ENABLED=true OTLP_TRACES_ENDPOINT=http://build.invalid:4318/v1/traces \
    mvn -Pnative native:compile -DskipTests

# Stage 2: runtime image
FROM oraclelinux:9-slim
WORKDIR /app
COPY --from=builder /app/target/platform-core-service /app/platform-core-service
# Run as an unprivileged user
USER 1001:1001
EXPOSE 8080
ENTRYPOINT ["/app/platform-core-service"]