# Milestone 21, step 10: is Meta connected to the app? Then: your first real "Hi".
#
# Checks with Meta (passwords and tokens from the AWS secret, never shown):
#   1. the access token still works for your WhatsApp number (temporary tokens expire!)
#   2. Meta's webhook for this app points to OUR address, is active, and sends "messages"
#   3. the WhatsApp Business Account sends its messages to this app (fixed here if not)
# Then it asks you to send "Hi" from your phone and watches the app's log for up to
# 3 minutes. PASS only when the app has really sent its menu back to you.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\10-meta-check.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$url = Get-AppUrl
$svc = Get-AppService
if (-not $svc -or $svc.desiredCount -eq 0) { throw "The app is stopped. Run start-all.ps1 first." }
$values = Get-AppSecret
if (-not $values.META_APP_ID -or $values.WHATSAPP_APP_SECRET -like 'replace-with*') { throw "Meta's values are not saved yet. Run 9-meta-setup.ps1 first." }
$appToken = "$($values.META_APP_ID)|$($values.WHATSAPP_APP_SECRET)"
$failed = @()
function Test-Result($name, [bool]$ok, $detail) {
    if ($ok) { Write-Ok $name } else { Write-Host "   FAILED: $name`n           $detail" -ForegroundColor Red; $script:failed += $name }
}

Write-Step "Checking Meta's side"
# 1. The token
$number = Invoke-Http GET "$GraphUrl/$($values.META_PHONE_NUMBER_ID)?fields=display_phone_number" $null $values.WHATSAPP_ACCESS_TOKEN
Test-Result "1. access token works (number $($number.Json.display_phone_number))" ($number.Status -eq 200) `
    "Meta says: $(Get-MetaError $number). Make a new token and run 9-meta-setup.ps1 again."

# 2. The webhook address that Meta has for this app
$expected = "$url/api/whatsapp/webhook"
$subs = Invoke-Http GET "$GraphUrl/$($values.META_APP_ID)/subscriptions" $null $appToken
$wa = @($subs.Json.data) | Where-Object { $_.object -eq 'whatsapp_business_account' } | Select-Object -First 1
if ($subs.Status -ne 200) {
    Test-Result "2. webhook settings readable" $false "Meta says: $(Get-MetaError $subs)"
} elseif (-not $wa) {
    Test-Result "2. webhook is set" $false "Meta has no WhatsApp webhook for this app. Do 'Webhook' in docs/MILESTONES.md, Milestone 21 (Callback URL and Verify token), then run this again."
} else {
    Test-Result "2a. webhook address is ours" ($wa.callback_url -eq $expected) "Meta has $($wa.callback_url), but ours is $expected. Edit it in the dashboard."
    Test-Result "2b. webhook is active" ([bool]$wa.active) "Meta shows it as not active. Save it again in the dashboard."
    Test-Result "2c. webhook sends 'messages'" (@($wa.fields | ForEach-Object { $_.name }) -contains 'messages') `
        "In the dashboard's Webhook fields, find 'messages' and switch Subscribe on."
}

# 3. The WhatsApp Business Account must send its events to this app.
$apps = Invoke-Http GET "$GraphUrl/$($values.META_WABA_ID)/subscribed_apps" $null $values.WHATSAPP_ACCESS_TOKEN
$listed = @($apps.Json.data) | Where-Object { "$($_.whatsapp_business_api_data.id)" -eq "$($values.META_APP_ID)" }
if ($apps.Status -eq 200 -and -not $listed) {
    $added = Invoke-Http POST "$GraphUrl/$($values.META_WABA_ID)/subscribed_apps" $null $values.WHATSAPP_ACCESS_TOKEN
    Test-Result "3. business account sends its messages to this app (just switched on)" ($added.Status -eq 200 -and $added.Json.success) "Meta says: $(Get-MetaError $added)"
} else {
    Test-Result "3. business account sends its messages to this app" ($apps.Status -eq 200) "Meta says: $(Get-MetaError $apps). Check the WhatsApp Business Account ID and run 9-meta-setup.ps1 again."
}

if ($failed.Count -gt 0) {
    Write-Host "`nCHECK RESULT: FAIL ($($failed.Count) of the checks). Fix the red lines, then run this again." -ForegroundColor Red
    exit 1
}

# ---------------------------------------------------------------- 4. a real message
Write-Step "4. Your first real message"
Write-Host "   From YOUR phone (a number on the 'To' list in API Setup), send  Hi  on WhatsApp to"
Write-Host "   $($number.Json.display_phone_number)" -ForegroundColor Yellow
Read-Host "   Press Enter here, then send it (you have 3 minutes)"
$since = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()   # only what happens from now on
# What the app writes to its log, and what it means:
$signs = [ordered]@{
    'Sent WhatsApp reply to'                = 'PASS'
    'Could not send WhatsApp reply'         = 'Meta refused the reply. Its reason is in the log line above (for example an expired token, or your number is not on the To list).'
    'Rejected a WhatsApp webhook call'      = 'The message came with a wrong signature: the app secret in the AWS secret is not this app''s. Run 9-meta-setup.ps1 again.'
    'no shop is linked to it'               = 'The message went to a number that no shop is linked to. Run 9-meta-setup.ps1 again with the right Phone number ID.'
    'WHATSAPP_APP_SECRET is not set'        = 'The app has no app secret. Run 9-meta-setup.ps1 again.'
    'over the limit'                        = 'Too many messages in a minute from your phone (Milestone 15). Wait a minute and run this again.'
}
$verdict = $null
for ($i = 0; $i -lt 36 -and -not $verdict; $i++) {
    Start-Sleep -Seconds 5
    $found = Find-Aws logs filter-log-events --log-group-name $LogGroup --start-time $since
    foreach ($e in @($found.events)) {
        foreach ($sign in $signs.Keys) {
            if ("$($e.message)" -like "*$sign*") {
                Write-Host "   app log: $($e.message.Trim())"
                $verdict = $signs[$sign]
                break
            }
        }
        if ($verdict) { break }
    }
    if ($i % 6 -eq 5 -and -not $verdict) { Write-Host "   still waiting for your message..." }
}

Write-Host ""
if ($verdict -eq 'PASS') {
    Write-Host "CHECK RESULT: PASS"
    Write-Ok "a real WhatsApp message reached the app on AWS, and the menu was sent back. Look at your phone!"
    Write-Host "   To order, reply with item numbers, e.g.  1 x2, 3"
} elseif ($verdict) {
    Write-Host "CHECK RESULT: FAIL" -ForegroundColor Red
    Write-Host "   $verdict" -ForegroundColor Red
    exit 1
} else {
    Write-Host "CHECK RESULT: FAIL: no message reached the app in 3 minutes." -ForegroundColor Red
    Write-Host "   Meta did not call the app. The usual reasons, in order:"
    Write-Host "   - the Meta app is still 'In development': switch App Mode to Live (docs/MILESTONES.md, Milestone 21, step 'Live')"
    Write-Host "   - your phone's number is not on the 'To' list in API Setup"
    Write-Host "   - you wrote to a different number than the one shown above"
    exit 1
}
