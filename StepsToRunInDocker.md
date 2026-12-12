Before running Make sure Dockerfile, docker-compose.yml and .dockerignore 
in the project root are the new versions

Open PowerShell in the project folder:

powershell
cd E:\SAAS\JAVA25ALLOCATION\spring-modulith-main
docker compose up --build

Check it
Open http://localhost:8080/actuator/health. It should show "status":"UP".
Run your six Bruno requests.
If Bruno says "agent not found", the new volume may be empty. 
Run the two INSERT scripts in DBeaver (connected to localhost:5432) once.

INSERT INTO agents (id, agent_id, name, status, inbox_id, created_at, updated_at, last_activity_at, version)
VALUES (1, 'AGENT001', 'Test Agent 1', 'ONLINE', 1, now(), now(), now(), 0);

INSERT INTO conversations (id, conversation_id, status, inbox_id, created_at, updated_at, version)
VALUES (1, 'CONV001', 'UNASSIGNED', 1, now(), now(), 0),
(2, 'CONV002', 'UNASSIGNED', 1, now(), now(), 0),
(3, 'CONV003', 'UNASSIGNED', 1, now(), now(), 0);

Stop
powershell
docker compose down

Run again later

After the first build, starting again is quick:

powershell
docker compose up
Use --build only after you change code.

- Agent status
- Agent heartbeat
- available agent
- single convo
- bulk assign
- round-robin queue 

#--------------------------------------------------------------------------------------------
docker-compose.yml

## Stage 1: build the Linux native binary
#FROM ghcr.io/graalvm/native-image-community:25 AS builder
#WORKDIR /app
#
#RUN microdnf install -y tar gzip findutils \
# && curl -fsSL https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.tar.gz | tar xz -C /opt \
# && ln -s /opt/apache-maven-3.9.9/bin/mvn /usr/local/bin/mvn
#
#COPY pom.xml .
#COPY src ./src
#RUN mvn -Pnative native:compile -DskipTests
#
## Stage 2: runtime image
#FROM oraclelinux:9-slim
#WORKDIR /app
#COPY --from=builder /app/target/smartparking-system /app/smartparking-system
#EXPOSE 8080
#ENTRYPOINT ["/app/smartparking-system"]

#--------------------------------------------------------------------------------------------
docker file 
#services:

#  postgres:
#    image: postgres:16-alpine
#    container_name: allocation-postgres
#    environment:
#      POSTGRES_DB: allocation_db
#      POSTGRES_USER: postgres
#      POSTGRES_PASSWORD: postgres
#    ports:
#      - "5432:5432"
#    volumes:
#      - postgres_data:/var/lib/postgresql/data
#    healthcheck:
#      test: ["CMD-SHELL", "pg_isready -U postgres"]
#      interval: 10s
#      timeout: 5s
#      retries: 5
#
#  app:
#    build:
#      context: .
#      dockerfile: Dockerfile          # use Dockerfile.jvm for the JVM fallback
#    container_name: chatwoot-allocation-engine
#    environment:
#      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/allocation_db
#      SPRING_DATASOURCE_USERNAME: postgres
#      SPRING_DATASOURCE_PASSWORD: postgres
#      SPRING_JPA_HIBERNATE_DDL_AUTO: update
#    ports:
#      - "8080:8080"
#    depends_on:
#      postgres:
#        condition: service_healthy
#    restart: on-failure
#
#volumes:
#  postgres_data: