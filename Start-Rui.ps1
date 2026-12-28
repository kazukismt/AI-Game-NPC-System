$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
# The save path also identifies the village in Qdrant.
$env:NPC_DATA_DIR = Join-Path $PSScriptRoot 'RuiDemo\Village'
if (!(Test-Path "$env:NPC_DATA_DIR\journal")) { throw 'Demo journal missing. Check the original folder.' }
if (!$env:OPENAI_API_KEY) {
    $key = Read-Host 'OpenAI API key' -AsSecureString
    $env:OPENAI_API_KEY = [System.Net.NetworkCredential]::new('', $key).Password
}
if (!$env:OPENAI_API_KEY) {throw 'Missing OpenAI key'}
# Docker can return before Qdrant is ready.
docker start ravenwood-qdrant
if ($LASTEXITCODE -ne 0) {throw 'Start Docker Desktop, wait for the engine and try again.'}
for ($n=0; $n -lt 20; $n++) {
    try {Invoke-RestMethod 'http://127.0.0.1:16333/readyz' -TimeoutSec 2; break}
    catch {Start-Sleep 1}
}
if ($n -eq 20) {throw 'Qdrant is not ready'}
$env:NPC_CHAT_PROVIDER = 'openai'
$env:NPC_MEMORY_PROVIDER = 'openai'
# Ignore any seed left over from the two-node demo.
$env:NPC_CLUSTER_PORT = '0'
Remove-Item Env:NPC_CLUSTER_SEED -ErrorAction SilentlyContinue
$env:NPC_WEB_PORT = '8080'
if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 8080) {throw 'Port 8080 is busy. Stop the previous server first.'}
java -jar target/ai-game-npc-1.0.0-SNAPSHOT.jar --web

