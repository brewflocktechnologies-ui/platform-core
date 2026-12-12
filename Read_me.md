sonarqube: admin #Admin123456

sqp_2e20a2b03001c9b12b0b824ec0297f50327ce1ae


$env:JAVA_HOME = "E:\SAAS\JAVA25ALLOCATION\graalvm-jdk-25\graalvm-jdk-25.0.4+7.1"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
mvn clean verify -Pcoverage org.sonarsource.scanner.maven:sonar-maven-plugin:sonar "-Dsonar.token=sqp_2e20a2b03001c9b12b0b824ec0297f50327ce1ae"

# =============================================================================
To run: 

$env:JAVA_HOME = "E:\SAAS\JAVA25ALLOCATION\graalvm-jdk-25\graalvm-jdk-25.0.4+7.1"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ADMIN_PASSWORD = "Admin#123456"

mvn clean -Pdev
mvn -U -Pdev dependency:resolve
mvn spring-boot:run -Pdev "-Dspring-boot.run.profiles=dev"

http://localhost:8081/swagger-ui/index.html

http://localhost:8081/v3/api-docs

.\target\smartparking-system.exe  If this not works paste the below things in terminal and try this again 



//native build 
$env:JAVA_HOME = "E:\SAAS\JAVA25ALLOCATION\graalvm-jdk-25\graalvm-jdk-25.0.4+7.1"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
mvn clean -Pnative native:compile 

.\target\platform-core-service.exe --server.port=8081

mvn clean verify "-Dit.test=AllocationE2EIT"  - 

# ===============================================================================

E2E regression TESTING: 

# Everything: 111 unit tests, then the 21 E2E tests
mvn clean verify

# Only the E2E class (faster)
mvn test-compile failsafe:integration-test failsafe:verify "-Dit.test=AllocationE2EIT"

# Only the unit tests
mvn test

# ================================================================================

LOAD TESTING:

# One-time: seed 3 agents (INSERT 0 3, or INSERT 0 0 if they exist)
docker exec -it allocation-postgres psql -U postgres -d allocation_db -c "INSERT INTO agents (id, agent_id, name, inbox_id, status, created_at, updated_at, version) VALUES (900001,'load-agent-1','Load Agent 1',1,'ONLINE',now(),now(),0),(900002,'load-agent-2','Load Agent 2',1,'ONLINE',now(),now(),0),(900003,'load-agent-3','Load Agent 3',1,'ONLINE',now(),now(),0) ON CONFLICT DO NOTHING;"

# Smoke: 1 user, 30 seconds
k6 run -e PROFILE=smoke -e AGENT_IDS=900001,900002,900003 allocation-load.js

# Load: ramps to 20 users, about 2 minutes (the one that passed)
k6 run -e AGENT_IDS=900001,900002,900003 allocation-load.js

# Stress: ramps to 100 users (optional)
k6 run -e PROFILE=stress -e AGENT_IDS=900001,900002,900003 allocation-load.js

# =================================================================================

CONTRACT TESTING (MICROCKS)

application should be running and then in new terminal run the below command

.\microcks-import.ps1


IN UI: ADD IMPORTERS - http://host.docker.internal:8081/v3/api-docs

inside api | service - new run - url:  http://host.docker.internal:8081 runner: open api3 

