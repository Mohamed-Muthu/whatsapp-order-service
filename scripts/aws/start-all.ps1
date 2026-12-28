# Milestone 20: starts EVERYTHING for a practice session, in the right order.
#   1. database, Kafka server and cache are started together (they take minutes)
#   2. waits until each is ready; the cache's new address goes into the secret
#   3. then the app (it reads the secret when it starts, so it gets the new address)
# Everything running costs about $0.08 an hour (see docs/MILESTONES.md). When you are
# done, run stop-all.ps1.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1
# Safe to run again: what already runs is left alone.

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account
Get-AppSecret | Out-Null   # stops here if step 2 was not done

# The database first: it is the most likely to meet "no capacity" in its zone. If so,
# the script stops before anything else was started. If Kafka then can't start, the
# database is stopped again, so a failed start leaves nothing using credits.
Write-Step "1. Starting the database, the Kafka server and the cache"
Start-Database
try {
    Start-Kafka
} catch {
    Write-Host "   The Kafka server can't start, so the database is stopped again (nothing left using credits)..." -ForegroundColor Yellow
    Stop-Database
    throw
}
New-Cache

Write-Step "2. Waiting until they are ready (about 5 to 10 minutes, the window may stay quiet)"
Wait-Kafka
Wait-Database
Wait-Cache

Write-Step "3. The app"
if (-not (Get-AppService)) {
    Write-Host "   The app is not set up yet. Next: powershell -ExecutionPolicy Bypass -File scripts\aws\7-app.ps1"
    exit 0
}
Set-AppCount 1
if (-not (Wait-AppReady)) {
    Write-Host ""
    Write-Host "FAILED: the app did not start. The reasons are above. Copy this window's text to Claude (it holds no passwords)." -ForegroundColor Red
    Write-Host "To stop everything meanwhile: stop-all.ps1"
    exit 1
}
Write-Ok "the app runs"
Write-Host "`nEverything is running (about `$0.08 an hour). Test it: powershell -ExecutionPolicy Bypass -File scripts\aws\8-app-check.ps1"
Write-Host "When you are done:  powershell -ExecutionPolicy Bypass -File scripts\aws\stop-all.ps1"
