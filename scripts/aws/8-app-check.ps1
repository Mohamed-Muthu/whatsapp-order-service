# Milestone 20, step 8: test the app on AWS through its https address (free).
#
# Does what a phone app and Meta would do, and passes ONLY if every check passes:
#   1. GET  /api/health                       answers "UP"   (waits up to 3 minutes)
#   2. POST /api/auth/login (owner)           gives a login token
#   3. GET  /api/orders WITH the token        200: the database works
#   4. GET  /api/orders WITHOUT a token       401: strangers are kept out
#   5. GET  /api/whatsapp/webhook (Meta's test, right token)   echoes our random number
#   6. GET  /api/whatsapp/webhook (wrong token)                403
# Passwords and tokens are read from the secret and never printed.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\8-app-check.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$url = Get-AppUrl
$svc = Get-AppService
if (-not $svc -or $svc.desiredCount -eq 0) { throw "The app is stopped. Run start-all.ps1 first." }
$values = Get-AppSecret

$failed = @()
function Test-Result($name, [bool]$ok, $detail) {
    if ($ok) { Write-Ok "$name" }
    else {
        Write-Host "   FAILED: $name ($detail)" -ForegroundColor Red
        $script:failed += $name
    }
}

# Which version is running: the image of the newest deployment (the one ECS calls PRIMARY).
$primary = @($svc.deployments) | Where-Object { $_.status -eq 'PRIMARY' } | Select-Object -First 1
$taskDef = if ($primary -and $primary.taskDefinition) { $primary.taskDefinition } else { $svc.taskDefinition }
$version = 'unknown'
$td = Find-Aws ecs describe-task-definition --task-definition $taskDef
if ($td) { $version = (@($td.taskDefinition.containerDefinitions)[0].image -split ':')[-1] }
Write-Step "Testing $url (version $version)"
if (@($svc.deployments).Count -gt 1) {
    Write-Host "   Note: ECS is still switching versions; the old one may answer some requests." -ForegroundColor Yellow
}
if (-not $env:ORDER_APP_TEST_URL) { Test-Result "the address uses https" ($url -like 'https://*') $url }

# 1. API Gateway finds the app only after it has registered; the app needs about a minute to start.
Write-Host "   1. waiting for /api/health (up to 3 minutes)..."
$health = $null
for ($i = 0; $i -lt 36; $i++) {
    $health = Invoke-Http GET "$url/api/health"
    if ($health.Status -eq 200 -and $health.Body -match '"status"\s*:\s*"UP"') { break }
    Start-Sleep -Seconds 5
}
$why = "last answer: $($health.Status)"
if ($health.Status -eq 503) { $why += ' = API Gateway cannot reach the app yet' }
if ($health.Status -eq 0) { $why += " = no answer: $($health.Body)" }
Test-Result "1. health answers UP" ($health.Status -eq 200 -and $health.Body -match '"status"\s*:\s*"UP"') $why

if ($failed.Count -eq 0) {
    # 2. Log in as the shop owner, with the password from the secret (not shown).
    $login = Invoke-Http POST "$url/api/auth/login" @{ username = $values.OWNER_USERNAME; password = $values.OWNER_PASSWORD }
    $token = $null
    if ($login.Status -eq 200) { $token = $login.Json.accessToken }
    Test-Result "2. owner login gives a token" ([bool]$token) "status $($login.Status)"

    # 3 and 4. The orders list needs the database, and must refuse strangers.
    $withToken = Invoke-Http GET "$url/api/orders" $null $token
    Test-Result "3. orders WITH the token: 200 (database works)" ($withToken.Status -eq 200) "status $($withToken.Status)"
    $noToken = Invoke-Http GET "$url/api/orders"
    Test-Result "4. orders WITHOUT a token: 401 (strangers kept out)" ($noToken.Status -eq 401) "status $($noToken.Status)"

    # 5 and 6. What Meta does when you save the webhook address (Milestone 21).
    $challenge = "$(Get-Random -Minimum 100000000 -Maximum 999999999)"
    $verify = Invoke-Http GET ("$url/api/whatsapp/webhook?hub.mode=subscribe&hub.verify_token=" +
        [uri]::EscapeDataString($values.WHATSAPP_VERIFY_TOKEN) + "&hub.challenge=$challenge")
    Test-Result "5. webhook: Meta's test with the right token echoes $challenge" ($verify.Status -eq 200 -and $verify.Body.Trim() -eq $challenge) "status $($verify.Status)"
    $wrong = Invoke-Http GET "$url/api/whatsapp/webhook?hub.mode=subscribe&hub.verify_token=wrong-token&hub.challenge=$challenge"
    Test-Result "6. webhook: a wrong token gets 403" ($wrong.Status -eq 403) "status $($wrong.Status)"
}

Write-Host ""
if ($failed.Count -eq 0) {
    Write-Host "CHECK RESULT: PASS"
    Write-Ok "the app works at $url (version $version)"
    Write-Host "   Meta's webhook address (Milestone 21): $url/api/whatsapp/webhook"
} else {
    Write-Host "CHECK RESULT: FAIL ($($failed.Count) of the checks)"
    Show-AppProblem
    Write-Host ""
    Write-Host "FAILED: see the red lines and the reasons above. Copy this window's text to Claude (it holds no passwords)." -ForegroundColor Red
    exit 1
}
