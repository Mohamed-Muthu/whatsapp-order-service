# Milestone 18, step 2: one secret with all the app's passwords (about $0.40 a month).
#
# AWS makes strong random passwords for us. They go straight into Secrets
# Manager and are never written in a file or in the code. Later, ECS reads
# them from here and gives them to the app as environment variables.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\2-secret.ps1
# To see the values (for example the owner password to log in):
#   aws secretsmanager get-secret-value --secret-id order-service/app --query SecretString --output text

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

Write-Step "Secret $SecretName"
if (Find-Aws secretsmanager describe-secret --secret-id $SecretName) {
    Write-Ok "already there, nothing changed"
    exit 0
}

function New-RandomPassword([int]$length) {
    $pw = & aws secretsmanager get-random-password --password-length $length --exclude-punctuation `
        --query RandomPassword --output text
    if ($LASTEXITCODE -ne 0) { throw "Could not make a random password" }
    return $pw.Trim()
}

$values = [ordered]@{
    DB_USERNAME           = 'orders_admin'
    DB_PASSWORD           = New-RandomPassword 32
    JWT_SECRET            = New-RandomPassword 48
    OWNER_SHOP_NAME       = 'My Shop'
    OWNER_USERNAME        = 'owner'
    OWNER_PASSWORD        = New-RandomPassword 20
    ADMIN_USERNAME        = 'admin'
    ADMIN_PASSWORD        = New-RandomPassword 24
    WHATSAPP_VERIFY_TOKEN = New-RandomPassword 24
    # From Meta's dashboard, in Milestone 21. Until then the app runs, but
    # real WhatsApp messages would be refused.
    WHATSAPP_APP_SECRET   = 'replace-with-meta-app-secret'
    WHATSAPP_ACCESS_TOKEN = 'replace-with-meta-access-token'
}

$tmp = [System.IO.Path]::GetTempFileName()
try {
    [System.IO.File]::WriteAllText($tmp, ($values | ConvertTo-Json -Compress))
    Invoke-Aws secretsmanager create-secret --name $SecretName `
        --description "Order service settings (Milestone 18)" --secret-string "file://$tmp" | Out-Null
} finally {
    Remove-Item $tmp -ErrorAction SilentlyContinue
}
Write-Ok "created with: $($values.Keys -join ', ')"

Write-Host "`nStep 2 done. Next: powershell -ExecutionPolicy Bypass -File scripts\aws\3-database.ps1"
