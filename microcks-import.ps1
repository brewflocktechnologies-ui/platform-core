# Downloads the app's OpenAPI spec and uploads it to Microcks.
# Usage (app and Microcks must both be running):
#   .\microcks-import.ps1
#   .\microcks-import.ps1 -AppUrl http://localhost:8081 -MicrocksUrl http://localhost:8585
param(
    [string]$AppUrl = "http://localhost:8081",
    [string]$MicrocksUrl = "http://localhost:8585"
)

$spec = "openapi.json"

Write-Host "Downloading spec from $AppUrl/v3/api-docs ..."
curl.exe -s -f "$AppUrl/v3/api-docs" -o $spec
if ($LASTEXITCODE -ne 0) { Write-Error "Could not download the spec. Is the app running on $AppUrl ?"; exit 1 }

Write-Host "Uploading $spec to Microcks at $MicrocksUrl ..."
curl.exe -s -f -X POST "$MicrocksUrl/api/artifact/upload?mainArtifact=true" -F "file=@$spec"
if ($LASTEXITCODE -ne 0) { Write-Error "Upload failed. Is Microcks running on $MicrocksUrl ?"; exit 1 }

Write-Host ""
Write-Host "Done. Open $MicrocksUrl and look under APIs | Services."