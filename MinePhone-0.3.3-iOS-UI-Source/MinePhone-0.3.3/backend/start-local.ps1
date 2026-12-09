$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not (Test-Path 'node_modules')) {
    npm install
}
if (-not $env:MINEPHONE_TOKEN_SECRET) {
    $env:MINEPHONE_TOKEN_SECRET = node -e "process.stdout.write(require('node:crypto').randomBytes(48).toString('hex'))"
}
if (-not $env:PORT) { $env:PORT = '8080' }
Write-Host "Starting MinePhone backend on port $env:PORT"
Write-Host "For public hosting, set NODE_ENV=production and configure a persistent data file."
npm start
