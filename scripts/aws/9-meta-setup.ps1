# Milestone 21, step 9: connect your Meta app to the app on AWS.
#
# It asks for 5 values from Meta's dashboard (see docs/MILESTONES.md, Milestone 21, for where each is).
# The two SECRET ones (access token, app secret) are typed hidden, like a
# password: they never show on screen, and you never paste them into a chat.
# Then it:
#   1. asks Meta whether the token and phone number id work (before saving anything)
#   2. saves all five in the AWS secret
#   3. restarts the app, so it reads the new values
#   4. links your shop to the WhatsApp number, and offers to add 3 sample products
#   5. copies the webhook's verify token to the clipboard for Meta's dashboard
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\9-meta-setup.ps1
# Run it again any time, e.g. with a new access token.

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$url = Get-AppUrl
$svc = Get-AppService
if (-not $svc -or $svc.desiredCount -eq 0) { throw "The app is stopped. Run start-all.ps1 first." }
$privacy = Invoke-Http GET "$url/privacy"
if ($privacy.Status -ne 200) {
    throw "The app has no /privacy page yet (status $($privacy.Status)). Put version v2 live first: scripts\push-to-ecr.cmd v2, then 7-app.ps1 v2."
}
$values = Get-AppSecret

function Read-Hidden($prompt) {
    # (When the input comes from a file instead of the keyboard, as in our tests, read it plainly.)
    if ([Console]::IsInputRedirected) { return "$(Read-Host $prompt)".Trim() }
    $secure = Read-Host $prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return ([Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)).Trim() }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}
function Read-Digits($prompt, $current) {
    $hint = if ($current) { " (Enter = keep $current)" } else { "" }
    $answer = "$(Read-Host "$prompt$hint")".Trim()
    if (-not $answer -and $current) { $answer = $current }
    if ($answer -notmatch '^\d{5,50}$') { throw "'$answer' is not a Meta id: it should be only digits. Nothing was saved." }
    return $answer
}

# ---------------------------------------------------------------- 1. ask
Write-Step "1. The values from Meta's dashboard"
$appId   = Read-Digits "App ID (App settings > Basic)" $values.META_APP_ID
$phoneId = Read-Digits "Phone number ID (WhatsApp: API Setup)" $values.META_PHONE_NUMBER_ID
$wabaId  = Read-Digits "WhatsApp Business Account ID (WhatsApp: API Setup)" $values.META_WABA_ID
Write-Host "   The next two are typed HIDDEN: you see nothing while you paste. Paste with a right-click, then press Enter."
$token = Read-Hidden "Access token (paste, then Enter)"
if ($token.Length -lt 50 -or $token -notmatch '^EA') { throw "That does not look like a Meta access token (they start with EA and are long). Nothing was saved." }
$appSecret = Read-Hidden "App secret (App settings > Basic > Show; paste, then Enter)"
if ($appSecret -notmatch '^[0-9a-fA-F]{32}$') { throw "That does not look like an app secret (32 letters a-f and digits). Nothing was saved." }
Write-Ok "token: $($token.Length) characters, app secret: 32 characters (not shown)"

# ---------------------------------------------------------------- 2. check with Meta
Write-Step "2. Asking Meta whether they work"
$number = Invoke-Http GET "$GraphUrl/${phoneId}?fields=display_phone_number,verified_name" $null $token
if ($number.Status -ne 200) { throw "Meta refused the token or the phone number id: $(Get-MetaError $number). Nothing was saved." }
Write-Ok "token works for number $($number.Json.display_phone_number) ($($number.Json.verified_name))"
# The app token is "app id|app secret"; Meta accepts it only if the secret is right.
$app = Invoke-Http GET "$GraphUrl/${appId}?fields=name" $null "$appId|$appSecret"
if ($app.Status -ne 200) { throw "Meta refused the App ID / app secret pair: $(Get-MetaError $app). Nothing was saved." }
Write-Ok "app secret is right for app '$($app.Json.name)'"

# ---------------------------------------------------------------- 3. save + restart
Write-Step "3. Saving them in the AWS secret and restarting the app"
Set-AppSecretValues @{
    WHATSAPP_ACCESS_TOKEN = $token
    WHATSAPP_APP_SECRET   = $appSecret
    META_APP_ID           = $appId
    META_PHONE_NUMBER_ID  = $phoneId
    META_WABA_ID          = $wabaId
}
$token = $null; $appSecret = $null
Write-Ok "saved in $SecretName"
Set-AppCount 1   # a new copy of the app starts and reads the new values; the old one stops after
if (-not (Wait-AppReady)) { throw "The app did not restart (reasons above)." }
Write-Ok "the app runs with Meta's values"

# ---------------------------------------------------------------- 4. shop + menu
Write-Step "4. Your shop"
$adminToken = Get-AppToken $url '/api/admin/login' $values.ADMIN_USERNAME $values.ADMIN_PASSWORD
$shops = Invoke-Http GET "$url/api/admin/shops" $null $adminToken
$shop = @($shops.Json) | Where-Object { $_.name -eq $values.OWNER_SHOP_NAME } | Select-Object -First 1
if (-not $shop) { $shop = @($shops.Json) | Select-Object -First 1 }
if (-not $shop) { throw "The app has no shop yet. Send this window to Claude." }
$link = Invoke-Http PUT "$url/api/admin/shops/$($shop.id)/whatsapp" @{ phoneNumberId = $phoneId } $adminToken
if ($link.Status -ne 200) { throw "Could not link the shop to the WhatsApp number (status $($link.Status) $($link.Body))." }
Write-Ok "shop '$($shop.name)' answers messages to WhatsApp number id $phoneId"

$ownerToken = Get-AppToken $url '/api/auth/login' $values.OWNER_USERNAME $values.OWNER_PASSWORD
$products = Invoke-Http GET "$url/api/products" $null $ownerToken
if ($products.Status -ne 200) { throw "Could not read the products (status $($products.Status))." }
$count = [int]$products.Json.totalElements   # the list comes in pages; this is the total
if ($count -gt 0) {
    Write-Ok "the menu has $count products"
} else {
    $answer = Read-Host "The menu is empty. Add 3 sample products (Tea 20, Coffee 30, Samosa 15)? Type yes to add them"
    if ("$answer".Trim() -eq 'yes') {
        foreach ($p in @(@{ name = 'Tea'; price = 20; stock = 100 }, @{ name = 'Coffee'; price = 30; stock = 100 }, @{ name = 'Samosa'; price = 15; stock = 50 })) {
            $made = Invoke-Http POST "$url/api/products" $p $ownerToken
            if ($made.Status -notin 200, 201) { throw "Could not add $($p.name) (status $($made.Status))." }
        }
        Write-Ok "3 products added (change them later with the products API)"
    } else { Write-Host "   OK, none added. Customers will hear that the menu is empty." }
}

# ---------------------------------------------------------------- 5. what to paste into Meta
Write-Step "5. For Meta's dashboard (Use cases > Connect with customers through WhatsApp > Customise > Configuration)"
Write-Host "   Callback URL:     $url/api/whatsapp/webhook"
if (Get-Command Set-Clipboard -ErrorAction SilentlyContinue) {
    Set-Clipboard -Value $values.WHATSAPP_VERIFY_TOKEN
    Write-Host "   Verify token:     now in your clipboard (paste it with Ctrl+V; it is not shown here)"
} else {
    Write-Host "   Verify token:     run  aws secretsmanager get-secret-value --secret-id $SecretName  and use WHATSAPP_VERIFY_TOKEN"
}
Write-Host "   Privacy policy URL (App settings > Basic):  $url/privacy"
Write-Host "`nStep 9 done. Now do the Meta dashboard part in docs/MILESTONES.md (Milestone 21), then:"
Write-Host "   powershell -ExecutionPolicy Bypass -File scripts\aws\10-meta-check.ps1"
