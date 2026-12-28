# Milestone 18, step 1: the network rules (free).
#
# We use the "default VPC" that every AWS account already has in each region.
# Inside it we make two security groups (firewalls):
#   order-app-sg   for the app (Milestone 20). No rules yet.
#   order-data-sg  for the database and the cache. It lets in ONLY:
#                  port 5432 (PostgreSQL), 6379 (Valkey) and 9092 (Kafka,
#                  Milestone 19) from order-app-sg.
# So nothing on the internet, not even you, can reach the database directly.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\1-network.ps1
# Safe to run again: it skips what already exists.

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

Write-Step "Default VPC"
$vpcId = Get-DefaultVpcId
$subnets = (Invoke-Aws ec2 describe-subnets --filters "Name=vpc-id,Values=$vpcId" "Name=default-for-az,Values=true").Subnets
Write-Ok "$vpcId with $($subnets.Count) subnets in: $(($subnets.AvailabilityZone | Sort-Object) -join ', ')"

Write-Step "Security group for the app"
$app = Get-SecurityGroup 'order-app-sg' $vpcId
if (-not $app) {
    $created = Invoke-Aws ec2 create-security-group --group-name order-app-sg --vpc-id $vpcId `
        --description "Order service app (Milestone 18)"
    $app = Get-SecurityGroup 'order-app-sg' $vpcId
    Write-Ok "created $($created.GroupId)"
} else { Write-Ok "already there: $($app.GroupId)" }

Write-Step "Security group for the database and cache"
$data = Get-SecurityGroup 'order-data-sg' $vpcId
if (-not $data) {
    Invoke-Aws ec2 create-security-group --group-name order-data-sg --vpc-id $vpcId `
        --description "Order service database and cache: only the app may connect" | Out-Null
    $data = Get-SecurityGroup 'order-data-sg' $vpcId
    Write-Ok "created $($data.GroupId)"
} else { Write-Ok "already there: $($data.GroupId)" }

foreach ($port in 5432, 6379, 9092) {
    $exists = $data.IpPermissions | Where-Object { $_.FromPort -eq $port }
    if (-not $exists) {
        Invoke-Aws ec2 authorize-security-group-ingress --group-id $data.GroupId `
            --protocol tcp --port $port --source-group $app.GroupId | Out-Null
        Write-Ok "port $port open for order-app-sg only"
    } else { Write-Ok "port $port rule already there" }
}

Write-Host "`nStep 1 done. Next: powershell -ExecutionPolicy Bypass -File scripts\aws\2-secret.ps1"
