Run the native exe on Windows
 
 1. Start Postgres in Docker (keep this window open):
 
 powershell
 docker compose up postgres
 
 2. Open a second PowerShell window and go to the project:
 
 powershell
 cd E:\SAAS\JAVA25ALLOCATION\spring-modulith-main
 
 3. Start the app:
 
 powershell
 .\target\smartparking-system.exe
 
 
 4. Check it: open http://localhost:8080/actuator/health (should show "status":"UP"), then use Bruno.
 
 5. Stop it: press Ctrl+C in the window running the exe.
 
 Rebuild the exe (only after code changes)
 
 Stop the exe first, then:
 
 powershell
 cd E:\SAAS\JAVA25ALLOCATION\spring-modulith-main
 $env:JAVA_HOME = "E:\SAAS\JAVA25ALLOCATION\graalvm-jdk-25\graalvm-jdk-25.0.4+7.1"
 $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
 mvn clean -Pnative native:compile -DskipTests
 
 Then run it again with step 3.


- Agent status
- Agent heartbeat
- available agent
- single convo
- bulk assign
- round-robin queue 