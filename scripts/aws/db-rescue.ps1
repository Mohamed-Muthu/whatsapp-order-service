# Milestone 20: when the stopped database can't start because AWS has no free
# database server of its size in its zone ("InsufficientDBInstanceCapacity"),
# and waiting 30 to 60 minutes did not help.
#
# A stopped database is tied to its zone. AWS allows only ONE change while it is
# stopped: its size (instance class). So this script tries, in this order:
#   1. start it as it is (maybe AWS has room again)
#   2. switch to the other Free plan size (db.t4g.micro <-> db.t3.micro), same zone,
#      same disk, then start it
#   3. make a COPY in another zone, from AWS's automatic backup ("point-in-time
#      restore": all data up to when it was stopped). Then DB_URL in the secret is
#      changed to the copy, and every script uses the copy from then on.
#      Only after that, and only if you type it, the old database is deleted.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\db-rescue.ps1
# When it is done, run start-all.ps1 again.

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$FreeClasses = 'db.t4g.micro', 'db.t3.micro'   # the two sizes the Free plan offers

function Get-Db($id) { return (Find-Aws rds describe-db-instances --db-instance-identifier $id).DBInstances | Select-Object -First 1 }

function Wait-Started($id) {
    Write-Host "   starting; waiting until it is ready (5 to 15 minutes, the window stays quiet)..."
    & aws rds wait db-instance-available --db-instance-identifier $id
    if ($LASTEXITCODE -ne 0) { throw "$id is still not ready. Run status.ps1 in 10 minutes." }
}

function Write-Done {
    Write-Host ""
    Write-Ok "the database runs. Next: powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1"
    Write-Host "(start-all starts Kafka, the cache and the app; the database is already running.)"
    exit 0
}

$db = Get-Db $DbId
if (-not $db) { throw "No database $DbId. Run 3-database.ps1 first." }
Write-Step "Database ${DbId}: $($db.DBInstanceStatus), $($db.DBInstanceClass) in $($db.AvailabilityZone)"
if ($db.DBInstanceStatus -eq 'available') { Write-Ok "it already runs, nothing to rescue"; Write-Done }
if ($db.DBInstanceStatus -ne 'stopped') { throw "The database is $($db.DBInstanceStatus). Wait until it is 'stopped' (status.ps1), then run this again." }

# ---------------------------------------------------------------- 1. as it is
Write-Step "1. Trying to start it as it is"
$attempt = Invoke-AwsOrError rds start-db-instance --db-instance-identifier $DbId
if ($attempt.Ok) { Wait-Started $DbId; Write-Done }
Write-Host "   $($attempt.Error)" -ForegroundColor Yellow
if ($attempt.Error -notmatch 'InsufficientDBInstanceCapacity') { throw "AWS refused for another reason (above). Send this window to Claude." }

# ---------------------------------------------------------------- 2. other size
$otherClass = @($FreeClasses | Where-Object { $_ -ne $db.DBInstanceClass })[0]
Write-Step "2. Switching to $otherClass (same zone, same disk), then starting"
Write-Host "   $otherClass is the other Free plan size (db.t3.micro is Intel and costs a little more than db.t4g.micro)."
$change = Invoke-AwsOrError rds modify-db-instance --db-instance-identifier $DbId --db-instance-class $otherClass --apply-immediately
$note = "Nothing was changed."
if ($change.Ok) {
    $note = "The only change: $DbId is now size $otherClass (it still works the same)."
    Start-Sleep -Seconds 10
    $attempt = Invoke-AwsOrError rds start-db-instance --db-instance-identifier $DbId
    if ($attempt.Ok) { Wait-Started $DbId; Write-Done }
    Write-Host "   $($attempt.Error)" -ForegroundColor Yellow
    if ($attempt.Error -notmatch 'InsufficientDBInstanceCapacity') { throw "AWS refused for another reason (above). Send this window to Claude." }
} else {
    Write-Host "   AWS did not allow the change: $($change.Error)" -ForegroundColor Yellow
}

# ---------------------------------------------------------------- 3. copy elsewhere
$newId = if ($DbId -match '^(.*)-(\d+)$') { "$($Matches[1])-$([int]$Matches[2] + 1)" } else { "$DbId-2" }
$zones = @((Invoke-Aws ec2 describe-availability-zones --filters "Name=state,Values=available").AvailabilityZones.ZoneName |
    Where-Object { $_ -ne $db.AvailabilityZone } | Sort-Object)
Write-Step "3. Copying the database into another zone as $newId"
Write-Host "   Your zone ($($db.AvailabilityZone)) has no room for either size. The copy is made from AWS's"
Write-Host "   automatic backup, with all data up to when the database was stopped, in: $($zones -join ', ')."
Write-Host "   The old database is NOT touched. You decide about it at the end."
$answer = Read-Host "Make the copy? Type yes to go on"
if ("$answer".Trim() -ne 'yes') { Write-Host "$note You can also just try start-all.ps1 again later."; exit 1 }

$data = Get-SecurityGroup 'order-data-sg' (Get-DefaultVpcId)
$made = [bool](Get-Db $newId)   # a copy from an earlier, interrupted run: just wait for it
if ($made) { Write-Ok "copy $newId already there (from an earlier run)" }
foreach ($class in $FreeClasses) {
    if ($made) { break }
    foreach ($zone in $zones) {
        $request = [ordered]@{
            SourceDBInstanceIdentifier = $DbId
            TargetDBInstanceIdentifier = $newId
            UseLatestRestorableTime    = $true
            DBInstanceClass            = $class
            AvailabilityZone           = $zone
            MultiAZ                    = $false
            PubliclyAccessible         = $false
            StorageType                = 'gp3'
            VpcSecurityGroupIds        = [string[]]@($data.GroupId)
            DeletionProtection         = $false
            Tags                       = @(@{ Key = 'project'; Value = 'order-service' })
        }
        $tmp = [System.IO.Path]::GetTempFileName()
        try {
            [System.IO.File]::WriteAllText($tmp, ($request | ConvertTo-Json -Depth 4 -Compress))
            $attempt = Invoke-AwsOrError rds restore-db-instance-to-point-in-time --cli-input-json "file://$tmp"
        } finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
        if ($attempt.Ok) { $made = $true; Write-Ok "copy started: $class in $zone"; break }
        Write-Host "   $class in ${zone}: $($attempt.Error)" -ForegroundColor Yellow
        if ($attempt.Error -notmatch 'InsufficientDBInstanceCapacity') { throw "AWS refused the copy for another reason (above). $note Send this window to Claude." }
    }
    if ($made) { break }
}
if (-not $made) { throw "No zone in $env:AWS_REGION has room for a small database right now. $note Try again in a few hours." }

Write-Host "   waiting until the copy is ready (10 to 20 minutes, the window stays quiet)..."
& aws rds wait db-instance-available --db-instance-identifier $newId
if ($LASTEXITCODE -ne 0) { throw "The copy $newId is still not ready. Run db-rescue.ps1 again in 10 minutes: it goes on from here." }
$copy = Get-Db $newId
# Keep 1 day of automatic backups on the copy too (needed for a future rescue).
Invoke-Aws rds modify-db-instance --db-instance-identifier $newId --backup-retention-period 1 --apply-immediately | Out-Null

Write-Step "Saving the copy in the secret"
Set-AppSecretValues @{
    DB_URL         = "jdbc:postgresql://$($copy.Endpoint.Address):5432/orders?sslmode=require"
    DB_INSTANCE_ID = $newId
}
Write-Ok "DB_URL now points to $newId; all scripts use $newId from now on"

# ---------------------------------------------------------------- the old one
Write-Step "The old database $DbId"
Write-Host "   It is no longer used. While it exists it costs about `$0.004 an hour (its disk), and AWS"
Write-Host "   starts it by itself 7 days after it was stopped (then it costs like a running one)."
Write-Host "   Its data is in the copy, up to when it was stopped."
$answer = Read-Host "To DELETE it for good, type: delete $DbId   (or just press Enter to keep it)"
if ("$answer".Trim() -eq "delete $DbId") {
    Invoke-Aws rds delete-db-instance --db-instance-identifier $DbId --skip-final-snapshot | Out-Null
    Write-Ok "$DbId is being deleted (its automatic backups are kept for a while)"
} else {
    Write-Ok "$DbId kept. status.ps1 lists it as 'old'; delete it later in the AWS console, or with delete-all.ps1."
}
$DbId = $newId
Write-Done
