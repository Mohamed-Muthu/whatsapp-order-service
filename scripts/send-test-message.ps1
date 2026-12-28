# Pretends to be Meta: sends a signed WhatsApp message to your local app.
#
# Run from the project folder in Windows cmd:
#   powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1
#
# Optional:  -Text "1 x2, 2 x1"  -Name "Ravi"  -From "919800000001"  -PhoneNumberId "1234567890"
#
# The app secret below must match WHATSAPP_APP_SECRET in compose.yaml.

param(
    [string]$Text = "Hi",
    [string]$Name = "Ravi",
    [string]$From = "919800000001",
    [string]$PhoneNumberId = "1234567890",
    [string]$AppSecret = "local-dev-app-secret",
    [string]$Url = "http://localhost:8080/api/whatsapp/webhook"
)

# A new id every time, like Meta's real message ids.
$messageId = "wamid.TEST" + [Guid]::NewGuid().ToString("N")

# The same JSON shape Meta sends (shortened).
$json = '{"object":"whatsapp_business_account","entry":[{"id":"WABA","changes":[{"field":"messages","value":{"messaging_product":"whatsapp","metadata":{"display_phone_number":"15550001111","phone_number_id":"' + $PhoneNumberId + '"},"contacts":[{"profile":{"name":"' + $Name + '"},"wa_id":"' + $From + '"}],"messages":[{"from":"' + $From + '","id":"' + $messageId + '","timestamp":"1797915000","type":"text","text":{"body":"' + $Text + '"}}]}}]}]}'

# Sign the EXACT bytes we send, with HMAC-SHA256 and the app secret.
$bodyBytes = [System.Text.Encoding]::UTF8.GetBytes($json)
$hmac = New-Object System.Security.Cryptography.HMACSHA256
$hmac.Key = [System.Text.Encoding]::UTF8.GetBytes($AppSecret)
$signature = "sha256=" + (($hmac.ComputeHash($bodyBytes) | ForEach-Object { $_.ToString("x2") }) -join "")

try {
    $response = Invoke-WebRequest -Uri $Url -Method Post -Body $bodyBytes -ContentType "application/json" `
        -Headers @{ "X-Hub-Signature-256" = $signature } -UseBasicParsing
    Write-Host "Sent message $messageId -> HTTP $($response.StatusCode)"
    Write-Host "Now look at the reply in the app log:  docker compose logs app --tail 20"
} catch {
    Write-Host "Failed: $($_.Exception.Message)"
}
