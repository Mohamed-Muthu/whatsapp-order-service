# Milestone 18, step 3: the PostgreSQL database on Amazon RDS
# (about $0.025 an hour while it runs; see docs/AWS-PLAN.md for the full cost table).
#
#   db.t4g.micro   the smallest size: 2 vCPU, 1 GB memory. Plenty for a start.
#   20 GB gp3      disk space
#   not public     only reachable from inside AWS, through order-data-sg
#   encrypted      the disk and backups are encrypted
#   1 day backups  AWS can bring the database back to any minute of the last day
#
# Creating takes about 10 minutes; this script waits and then saves the
# database address in the secret (DB_URL).
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\3-database.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$vpcId = Get-DefaultVpcId
$data = Get-SecurityGroup 'order-data-sg' $vpcId
if (-not $data) { throw "order-data-sg not found. Run 1-network.ps1 first." }
$secret = Get-AppSecret

Write-Step "Database $DbId"
$db = Find-Aws rds describe-db-instances --db-instance-identifier $DbId
if (-not $db) {
    # The newest PostgreSQL 17.x that RDS offers: the same major version as
    # our compose.yaml, so what we tested on your computer is what runs here.
    $versions = Invoke-Aws rds describe-db-engine-versions --engine postgres `
        --query "DBEngineVersions[?starts_with(EngineVersion, '17.')].EngineVersion"
    if (-not $versions) { throw "RDS offers no PostgreSQL 17 in $env:AWS_REGION. Send this message to Claude." }
    $version = @($versions)[-1]   # @() so one answer is still a list
    Write-Ok "PostgreSQL $version"
    # The settings go to AWS in a temporary file, not on the command line,
    # so the database password never shows on screen, in an error message,
    # or in the list of running programs. The file is deleted straight away.
    $request = [ordered]@{
        DBInstanceIdentifier  = $DbId
        Engine                = 'postgres'
        EngineVersion         = $version
        DBInstanceClass       = 'db.t4g.micro'
        AllocatedStorage      = 20
        StorageType           = 'gp3'
        StorageEncrypted      = $true
        DBName                = 'orders'
        MasterUsername        = $secret.DB_USERNAME
        MasterUserPassword    = $secret.DB_PASSWORD
        VpcSecurityGroupIds   = @($data.GroupId)
        PubliclyAccessible    = $false
        MultiAZ               = $false
        BackupRetentionPeriod = 1
        DeletionProtection    = $false
        Tags                  = @(@{ Key = 'project'; Value = 'order-service' })
    }
    $tmp = [System.IO.Path]::GetTempFileName()
    try {
        [System.IO.File]::WriteAllText($tmp, ($request | ConvertTo-Json -Depth 4 -Compress))
        Invoke-Aws rds create-db-instance --cli-input-json "file://$tmp" | Out-Null
    } finally {
        Remove-Item $tmp -ErrorAction SilentlyContinue
    }
    Write-Ok "creation started"
} else { Write-Ok "already there (status: $($db.DBInstances[0].DBInstanceStatus))" }

Write-Step "Waiting until it is ready (about 10 minutes, the window stays quiet)..."
& aws rds wait db-instance-available --db-instance-identifier $DbId
if ($LASTEXITCODE -ne 0) { throw "Still not ready. Run this script again in a few minutes." }

$db = (Invoke-Aws rds describe-db-instances --db-instance-identifier $DbId).DBInstances[0]
$address = $db.Endpoint.Address
Write-Ok "ready at $address"

Write-Step "Saving the address in the secret"
# sslmode=require: RDS only accepts encrypted connections.
Set-AppSecretValues @{ DB_URL = "jdbc:postgresql://${address}:5432/orders?sslmode=require" }
Write-Ok "DB_URL saved"

Write-Host "`nStep 3 done. Next: powershell -ExecutionPolicy Bypass -File scripts\aws\4-cache.ps1"
