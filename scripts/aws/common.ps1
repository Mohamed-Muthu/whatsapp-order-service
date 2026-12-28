# Shared helpers for the AWS scripts (Milestone 18). Not run on its own.
#
# Every script uses these names, so they can find what earlier scripts made:
#   security groups:  order-app-sg, order-data-sg
#   secret:           order-service/app
#   database:         order-db
#   cache:            order-cache
#   Kafka server:     order-kafka (EC2), with IAM role order-kafka-role
#   the app (M20):    see the names under "Milestone 20" below

$ErrorActionPreference = 'Continue'

# Safety: this computer may also have keys for ANOTHER AWS account (the
# "default" profile). These scripts only run when you have chosen a profile
# on purpose in this window, for example:
#   aws login --profile shop
#   set AWS_PROFILE=shop
if (-not $env:AWS_PROFILE) {
    Write-Host ""
    Write-Host "STOPPED: no AWS profile chosen in this window, so nothing was done." -ForegroundColor Red
    Write-Host "Run this first, in this same window, then try again:"
    Write-Host "   set AWS_PROFILE=shop"
    Write-Host ""
    exit 1
}
if (-not $env:AWS_REGION) { $env:AWS_REGION = 'ap-south-1' }   # Mumbai, unless you set another
$env:AWS_PAGER = ''                                             # print answers, don't page them

$SecretName = 'order-service/app'
$DbId       = 'order-db'      # unless db-rescue.ps1 made a copy: see the end of this file
$CacheName  = 'order-cache'
$KafkaName  = 'order-kafka'
$KafkaRole  = 'order-kafka-role'

# Windows PowerShell traps when passing values to aws.exe:
#  - an unquoted value with a comma (Name=x,Values=y) becomes a LIST, which
#    reaches AWS as "System.Object[]". So every such value is in "quotes".
#  - a list (like several subnet ids) must reach AWS as separate words.
# This turns everything into a flat list of plain words, and refuses anything else.
function ConvertTo-AwsArgs($items) {
    $flat = @()
    foreach ($item in $items) {
        foreach ($part in @($item)) {
            if ($null -eq $part -or ($part -isnot [string] -and $part -isnot [int] -and $part -isnot [long])) {
                throw "Script problem: a value for aws is not plain text. Send this message to Claude."
            }
            $flat += "$part"
        }
    }
    return ,$flat
}

# For error messages: the command with secret values replaced by ***,
# so it is safe to copy and share. (Our scripts pass secrets in files, but
# this is a second safety net.)
function Format-AwsCommand($awsArgs) {
    $secretFlags = '--master-user-password', '--secret-string', '--password', '--auth-token'
    $shown = @()
    for ($i = 0; $i -lt $awsArgs.Count; $i++) {
        $value = $awsArgs[$i]
        if ($i -gt 0 -and $secretFlags -contains $awsArgs[$i - 1] -and -not "$value".StartsWith('file://')) {
            $value = '***'
        }
        $shown += $value
    }
    return "aws " + ($shown -join ' ')
}

# Runs an AWS command and turns its JSON answer into a PowerShell object.
# If the command fails, AWS prints why, and the script stops here.
function Invoke-Aws {
    $awsArgs = ConvertTo-AwsArgs $args
    $out = & aws @awsArgs --output json
    if ($LASTEXITCODE -ne 0) {
        # Write-Host + exit instead of "throw": throw would also print the
        # script line, which is long and confusing. The message is safe to share.
        Write-Host ""
        Write-Host "STOPPED: this AWS command failed (AWS's reason is in the line above):" -ForegroundColor Red
        Write-Host "   $(Format-AwsCommand $awsArgs)"
        Write-Host "It is safe to copy this window's text to Claude: no passwords are shown."
        exit 1
    }
    if ($out) { return (($out -join "`n") | ConvertFrom-Json) }
}

# Like Invoke-Aws, but a failure does not stop the script: it returns
# Ok (true/false), Result (the answer) and Error (AWS's message), so the
# script can decide, for example "no capacity here, try the next zone".
function Invoke-AwsOrError {
    $awsArgs = ConvertTo-AwsArgs $args
    $lines = & aws @awsArgs --output json 2>&1
    # Windows PowerShell shows an EMPTY error line as "System.Management.Automation.RemoteException": drop those.
    $errors = @($lines | Where-Object { $_ -is [System.Management.Automation.ErrorRecord] }) | ForEach-Object { "$_" } |
        Where-Object { $_.Trim() -and $_.Trim() -ne 'System.Management.Automation.RemoteException' }
    $output = @($lines | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] })
    if ($LASTEXITCODE -ne 0) {
        return [pscustomobject]@{ Ok = $false; Result = $null; Error = ($errors -join "`n") }
    }
    $result = $null
    if ($output) { $result = (($output -join "`n") | ConvertFrom-Json) }
    return [pscustomobject]@{ Ok = $true; Result = $result; Error = '' }
}

# Like Invoke-Aws, but "not found" is a normal answer: it returns nothing.
function Find-Aws {
    $awsArgs = ConvertTo-AwsArgs $args
    $out = & aws @awsArgs --output json 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    if ($out) { return (($out -join "`n") | ConvertFrom-Json) }
}

# Shows which AWS account these commands will change, and asks before going on.
# With -TypeAccount, you must type the 12-digit account number (used before deleting).
function Confirm-Account([switch]$TypeAccount) {
    $me = Find-Aws sts get-caller-identity
    if (-not $me) {
        Write-Host "STOPPED: profile '$env:AWS_PROFILE' is not logged in. Run: aws login --profile $env:AWS_PROFILE" -ForegroundColor Red
        exit 1
    }
    Write-Host ""
    Write-Host "   AWS profile: $env:AWS_PROFILE"
    Write-Host "   AWS account: $($me.Account)" -ForegroundColor Yellow
    Write-Host "   Region:      $env:AWS_REGION"
    Write-Host "   Logged in as: $($me.Arn)"
    if ($TypeAccount) {
        $answer = Read-Host "Type the account number above to go on"
        if ("$answer".Trim() -ne $me.Account) { Write-Host "Not the same number. Nothing was changed."; exit 1 }
    } else {
        $answer = Read-Host "Is this your NEW shop account? Type yes to go on"
        if ("$answer".Trim() -ne 'yes') { Write-Host "Nothing was changed."; exit 1 }
    }
    return $me.Account
}

# Used by "trap" in every script: any unexpected error stops the script
# (instead of PowerShell carrying on with the next line) with a short message.
function Stop-Script($err) {
    Write-Host ""
    Write-Host "STOPPED: $($err.Exception.Message)" -ForegroundColor Red
    Write-Host "Nothing after this point was done. It is safe to copy this window's text to Claude."
    exit 1
}

function Write-Step($text) { Write-Host "`n== $text" -ForegroundColor Cyan }
function Write-Ok($text)   { Write-Host "   OK: $text" -ForegroundColor Green }

# The Kafka server, if one exists (not counting deleted ones).
function Get-KafkaInstance {
    $found = Invoke-Aws ec2 describe-instances --filters "Name=tag:Name,Values=$KafkaName" `
        "Name=instance-state-name,Values=pending,running,stopping,stopped"
    return $found.Reservations.Instances | Select-Object -First 1
}

function Get-DefaultVpcId {
    $vpcs = Invoke-Aws ec2 describe-vpcs --filters "Name=is-default,Values=true"
    if (-not $vpcs.Vpcs) { throw "This region ($env:AWS_REGION) has no default VPC. Send this message to Claude." }
    return $vpcs.Vpcs[0].VpcId
}

function Get-SecurityGroup($name, $vpcId) {
    $found = Invoke-Aws ec2 describe-security-groups --filters "Name=group-name,Values=$name" "Name=vpc-id,Values=$vpcId"
    return $found.SecurityGroups | Select-Object -First 1
}

# The secret's values, as an object with one property per setting.
function Get-AppSecret {
    $raw = Find-Aws secretsmanager get-secret-value --secret-id $SecretName
    if (-not $raw) { throw "Secret $SecretName not found. Run 2-secret.ps1 first." }
    return ($raw.SecretString | ConvertFrom-Json)
}

# Saves new values into the secret, keeping all the others.
# Goes through a temporary file because Windows PowerShell mangles JSON quotes
# on a command line. The file is deleted straight away.
function Set-AppSecretValues([hashtable]$changes) {
    $values = Get-AppSecret
    foreach ($key in $changes.Keys) {
        $values | Add-Member -NotePropertyName $key -NotePropertyValue $changes[$key] -Force
    }
    $tmp = [System.IO.Path]::GetTempFileName()
    try {
        [System.IO.File]::WriteAllText($tmp, ($values | ConvertTo-Json -Compress))
        Invoke-Aws secretsmanager put-secret-value --secret-id $SecretName --secret-string "file://$tmp" | Out-Null
    } finally {
        Remove-Item $tmp -ErrorAction SilentlyContinue
    }
}


# ---------------------------------------------------------------------------
# Milestone 20: the app on ECS Fargate, reached through API Gateway (HTTPS)
# ---------------------------------------------------------------------------
$RepoName      = 'order-service'         # ECR repository (Milestone 16)
$ClusterName   = 'order-cluster'         # ECS cluster (free: only a name for a group of tasks)
$AppName       = 'order-app'             # ECS service, task family and Cloud Map name
$ExecRole      = 'order-app-exec-role'   # lets ECS pull the image, write logs, read the secret
$LogGroup      = '/ecs/order-app'        # the app's log in CloudWatch, kept 7 days
$NamespaceName = 'order.internal'        # private address book: API Gateway finds the app here
$LinkName      = 'order-link'            # API Gateway's door into our network (VPC link)
$LinkSgName    = 'order-link-sg'         # firewall of that door
$ApiName       = 'order-api'             # API Gateway HTTP API: the https address
$AppPerHour    = 0.031                   # Fargate 0.5 vCPU + 1 GB (x86, Mumbai) + public IPv4

# Every setting the app reads from the secret. The app refuses to start if
# one is missing, so 7-app.ps1 checks them first and names the step to run.
$AppSecretKeys = 'DB_URL', 'DB_USERNAME', 'DB_PASSWORD', 'JWT_SECRET',
    'OWNER_SHOP_NAME', 'OWNER_USERNAME', 'OWNER_PASSWORD', 'ADMIN_USERNAME', 'ADMIN_PASSWORD',
    'WHATSAPP_VERIFY_TOKEN', 'WHATSAPP_APP_SECRET', 'WHATSAPP_ACCESS_TOKEN',
    'REDIS_HOST', 'REDIS_PORT', 'KAFKA_BOOTSTRAP_SERVERS'

# Sends a request as a JSON file (--cli-input-json). Safer than long
# "a=b,c=d" values, which Windows PowerShell can split or mangle.
function Invoke-AwsJson($service, $command, $request) {
    $tmp = [System.IO.Path]::GetTempFileName()
    try {
        [System.IO.File]::WriteAllText($tmp, ($request | ConvertTo-Json -Depth 10 -Compress))
        return Invoke-Aws $service $command --cli-input-json "file://$tmp"
    } finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
}

function Get-DefaultSubnetIds($vpcId) {
    $subnets = (Invoke-Aws ec2 describe-subnets --filters "Name=vpc-id,Values=$vpcId" "Name=default-for-az,Values=true").Subnets
    return [string[]]@($subnets | Sort-Object AvailabilityZone | ForEach-Object { $_.SubnetId })
}

# The ECS service, if it exists (a deleted one is "INACTIVE" and does not count).
function Get-AppService {
    $found = Find-Aws ecs describe-services --cluster $ClusterName --services $AppName
    return @($found.services) | Where-Object { $_.status -eq 'ACTIVE' } | Select-Object -First 1
}
function Get-Api      { return @((Invoke-Aws apigatewayv2 get-apis).Items) | Where-Object { $_.Name -eq $ApiName } | Select-Object -First 1 }
function Get-VpcLink  { return @((Invoke-Aws apigatewayv2 get-vpc-links).Items) | Where-Object { $_.Name -eq $LinkName } | Select-Object -First 1 }
function Get-Namespace { return @((Invoke-Aws servicediscovery list-namespaces).Namespaces) | Where-Object { $_.Name -eq $NamespaceName } | Select-Object -First 1 }
function Get-DiscoveryService($namespaceId) {
    $found = Invoke-Aws servicediscovery list-services --filters "Name=NAMESPACE_ID,Values=$namespaceId,Condition=EQ"
    return @($found.Services) | Where-Object { $_.Name -eq $AppName } | Select-Object -First 1
}

# When the app does not start: what ECS says, why tasks stopped, and the
# app's last log lines. The app never writes passwords to its log.
function Show-AppProblem {
    Write-Step "What ECS says (newest first):"
    $svc = Get-AppService
    @($svc.events) | Select-Object -First 6 | ForEach-Object { Write-Host "   $($_.message)" }
    $stopped = Find-Aws ecs list-tasks --cluster $ClusterName --service-name $AppName --desired-status STOPPED
    $arns = [string[]]@(@($stopped.taskArns) | Select-Object -First 3)
    if ($arns.Count -gt 0) {
        $tasks = Invoke-Aws ecs describe-tasks --cluster $ClusterName --tasks $arns
        foreach ($t in $tasks.tasks) {
            Write-Host "   stopped task: $($t.stoppedReason)" -ForegroundColor Yellow
            foreach ($c in $t.containers) {
                if ($c.reason -or $null -ne $c.exitCode) { Write-Host "      exit code $($c.exitCode) $($c.reason)" }
            }
        }
    }
    Write-Step "The app's last log lines:"
    $streams = Find-Aws logs describe-log-streams --log-group-name $LogGroup --order-by LastEventTime --descending --max-items 1
    $stream = @($streams.logStreams) | Select-Object -First 1
    if ($stream) {
        $events = Invoke-Aws logs get-log-events --log-group-name $LogGroup --log-stream-name $stream.logStreamName --limit 40
        @($events.events) | ForEach-Object { Write-Host "   $($_.message)" }
    } else { Write-Host "   (no log yet: the app never started; see the reasons above)" }
}

# Waits (up to 10 minutes) until ECS reports the new version running.
# Returns $true, or shows why not and returns $false.
function Wait-AppReady {
    Write-Step "Waiting until the app runs (usually 2 to 4 minutes)..."
    $last = ''
    for ($i = 0; $i -lt 60; $i++) {
        $svc = Get-AppService
        $primary = @($svc.deployments) | Where-Object { $_.status -eq 'PRIMARY' } | Select-Object -First 1
        $line = "tasks running: $($svc.runningCount) of $($svc.desiredCount), new version: $($primary.rolloutState)"
        if ($line -ne $last) { Write-Host "   $line"; $last = $line }
        if ($primary.rolloutState -eq 'COMPLETED' -and $svc.runningCount -eq $svc.desiredCount -and @($svc.deployments).Count -eq 1) {
            return $true
        }
        if ($primary.rolloutState -eq 'FAILED') { break }
        Start-Sleep -Seconds 10
    }
    Show-AppProblem
    return $false
}

# ----- start and stop, used by start-all / stop-all and the single scripts -----

function Start-Kafka {
    $kafka = Get-KafkaInstance
    if (-not $kafka) { throw "No Kafka server. Run 5-kafka.ps1 first." }
    if ($kafka.State.Name -in 'running', 'pending') { Write-Ok "Kafka server already $($kafka.State.Name)"; return }
    if ($kafka.State.Name -eq 'stopping') {
        Write-Host "   Kafka server still stopping, waiting..."
        & aws ec2 wait instance-stopped --instance-ids $kafka.InstanceId
    }
    $attempt = Invoke-AwsOrError ec2 start-instances --instance-ids $kafka.InstanceId
    if (-not $attempt.Ok) {
        Write-Host $attempt.Error -ForegroundColor Yellow
        if ($attempt.Error -match 'InsufficientInstanceCapacity') {
            # A stopped server can't move: its disk lives in that zone.
            throw ("AWS has no free $($kafka.InstanceType) in $($kafka.Placement.AvailabilityZone) right now. " +
                "Your Kafka data is safe on the disk. Try again in 30 to 60 minutes.")
        }
        throw "AWS refused to start the Kafka server (reason above)."
    }
    Write-Ok "Kafka server starting ($($kafka.InstanceType) in $($kafka.Placement.AvailabilityZone))"
}

function Wait-Kafka {
    $kafka = Get-KafkaInstance
    & aws ec2 wait instance-running --instance-ids $kafka.InstanceId
    if ($LASTEXITCODE -ne 0) { throw "The Kafka server did not start. Run status.ps1 and send its output to Claude." }
    Write-Ok "Kafka server running at $((Get-KafkaInstance).PrivateIpAddress) (Kafka answers about 1 minute later)"
}

function Stop-Kafka {
    $kafka = Get-KafkaInstance
    if (-not $kafka) { Write-Ok "no Kafka server"; return }
    if ($kafka.State.Name -in 'stopped', 'stopping') { Write-Ok "Kafka server already $($kafka.State.Name)"; return }
    Invoke-Aws ec2 stop-instances --instance-ids $kafka.InstanceId | Out-Null
    Write-Ok "Kafka server stopping (data kept)"
}

function Start-Database {
    for ($i = 0; $i -lt 30; $i++) {
        $db = Find-Aws rds describe-db-instances --db-instance-identifier $DbId
        if (-not $db) { throw "No database $DbId. Run 3-database.ps1 first." }
        $status = $db.DBInstances[0].DBInstanceStatus
        if ($status -ne 'stopping') { break }
        Write-Host "   database still stopping, waiting..."
        Start-Sleep -Seconds 20
    }
    if ($status -ne 'stopped') { Write-Ok "database is $status"; return }
    $attempt = Invoke-AwsOrError rds start-db-instance --db-instance-identifier $DbId
    if (-not $attempt.Ok) {
        Write-Host $attempt.Error -ForegroundColor Yellow
        if ($attempt.Error -match 'InsufficientDBInstanceCapacity') {
            throw ("AWS has no free database server of this size in its zone right now. Your data is safe. " +
                "Try again in 30 to 60 minutes. If it still fails, run db-rescue.ps1 (see docs/MILESTONES.md).")
        }
        throw "AWS refused to start the database (reason above)."
    }
    Write-Ok "database starting"
}

function Wait-Database {
    & aws rds wait db-instance-available --db-instance-identifier $DbId
    if ($LASTEXITCODE -ne 0) { throw "The database is still not ready. Run this script again in a few minutes." }
    Write-Ok "database ready"
}

function Stop-Database {
    $db = Find-Aws rds describe-db-instances --db-instance-identifier $DbId
    if (-not $db) { Write-Ok "no database"; return }
    $status = $db.DBInstances[0].DBInstanceStatus
    if ($status -in 'starting', 'configuring-enhanced-monitoring', 'backing-up', 'modifying', 'rebooting') {
        # A database can only be stopped once it is fully up.
        Write-Host "   database is $status; waiting until it can be stopped (up to 15 minutes)..."
        & aws rds wait db-instance-available --db-instance-identifier $DbId
        $status = (Invoke-Aws rds describe-db-instances --db-instance-identifier $DbId).DBInstances[0].DBInstanceStatus
    }
    if ($status -ne 'available') { Write-Ok "database is $status, not stopping it now"; return }
    Invoke-Aws rds stop-db-instance --db-instance-identifier $DbId | Out-Null
    Write-Ok "database stopping (data kept; AWS starts it again by itself after 7 days)"
}

# ---- The cache (Milestone 18; the "node" kind added in Milestone 22) ----
# Two kinds, both Valkey with encryption, both named order-cache:
#   serverless (default)  from about $0.009 an hour. AWS reaches it through a "VPC endpoint".
#   node                  one small server, cache.t4g.micro, $0.016 an hour in Mumbai.
#                         Its network card sits in our subnets directly: no VPC endpoint.
# The kind is kept in the secret as CACHE_TYPE (the app never reads it); 4-cache.ps1 node
# switches it. Neither kind can be stopped, so stop-all deletes it (it only holds copies).
$CacheSubnetGroup = 'order-cache-subnets'
$CacheNodeTypes   = 'cache.t4g.micro', 'cache.t3.micro'   # the second if AWS has no room for the first

function Get-CacheType {
    $raw = Find-Aws secretsmanager get-secret-value --secret-id $SecretName
    $t = if ($raw) { ($raw.SecretString | ConvertFrom-Json).CACHE_TYPE } else { $null }
    if ($t -eq 'node') { return 'node' } else { return 'serverless' }
}

# The cache that exists now, of either kind: Kind, Status, Address, Port, CreateTime. Or nothing.
function Get-Cache {
    $sl = @((Find-Aws elasticache describe-serverless-caches --serverless-cache-name $CacheName).ServerlessCaches)[0]
    if ($sl) {
        return [pscustomobject]@{ Kind = 'serverless'; Status = $sl.Status; Address = $sl.Endpoint.Address
            Port = $sl.Endpoint.Port; CreateTime = $sl.CreateTime; NodeType = '' }
    }
    $rg = @((Find-Aws elasticache describe-replication-groups --replication-group-id $CacheName).ReplicationGroups)[0]
    if ($rg) {
        $ep = @($rg.NodeGroups)[0].PrimaryEndpoint
        $nodeType = $rg.CacheNodeType
        return [pscustomobject]@{ Kind = 'node'; Status = $rg.Status; Address = $ep.Address
            Port = $ep.Port; CreateTime = $rg.ReplicationGroupCreateTime; NodeType = $nodeType }
    }
}

# AWS's own reason when the cache fails: ElastiCache events of THIS attempt only (from $since on).
# A new event can take a minute to appear, so it waits up to about a minute for one.
function Show-CacheEvents($kind, $since) {
    $sourceType = if ($kind -eq 'node') { 'replication-group' } else { 'serverless-cache' }
    $sinceTime = if ($since) { ([datetime]$since).ToUniversalTime().AddSeconds(-5) } else { (Get-Date).ToUniversalTime().AddHours(-2) }
    $msgs = @()
    for ($i = 0; $i -lt 5; $i++) {
        $ev = Find-Aws elasticache describe-events --source-type $sourceType --source-identifier $CacheName --duration 120
        $msgs = @(@($ev.Events) | Where-Object { $_ -and ([datetime]$_.Date).ToUniversalTime() -ge $sinceTime } | Sort-Object Date)
        if ($msgs) { break }
        if ($i -eq 0) { Write-Host "   waiting up to a minute for AWS's reason..." }
        Start-Sleep -Seconds 15
    }
    if (-not $msgs) {
        Write-Host "   AWS has not given a reason for this try yet (Console: ElastiCache, then Events)." -ForegroundColor Yellow
        return
    }
    Write-Host "   AWS says (this try only):" -ForegroundColor Yellow
    foreach ($m in $msgs) { Write-Host "     $($m.Date)  $($m.Message)" -ForegroundColor Yellow }
    if ($kind -ne 'node' -and @($msgs | Where-Object { $_.Message -like '*VPC endpoint*' })) { return (Test-VpcEndpointPermission) }
}

# A serverless cache is reached through a "VPC endpoint" that AWS creates with YOUR login's rights.
# This asks AWS, without creating anything (--dry-run), whether your login may create one.
function Test-VpcEndpointPermission {
    $vpcId = Get-DefaultVpcId
    $out = (& aws ec2 create-vpc-endpoint --dry-run --vpc-id $vpcId --vpc-endpoint-type Interface `
        --service-name "com.amazonaws.$($env:AWS_REGION).elasticache" 2>&1 | Out-String)
    if ($out -match 'DryRunOperation') {
        Write-Host "   Check: your login IS allowed to create VPC endpoints, so the cause is on AWS's side." -ForegroundColor Yellow
        Write-Host "   If this keeps happening, use the other kind of cache:  4-cache.ps1 node  (see docs/MILESTONES.md)." -ForegroundColor Yellow
        return 'allowed'
    } elseif ($out -match 'UnauthorizedOperation|AccessDenied') {
        Write-Host "   Check: your login is NOT allowed to create VPC endpoints (ec2:CreateVpcEndpoint)." -ForegroundColor Yellow
        Write-Host "   Running again will fail the same way. Copy this window's text to Claude." -ForegroundColor Yellow
        return 'denied'
    } else {
        Write-Host "   Check: could not test the VPC endpoint permission:" -ForegroundColor Yellow
        Write-Host "   $(($out -split "`n" | Where-Object { $_ -match '\S' } | Select-Object -First 2) -join ' ')" -ForegroundColor Yellow
    }
}

# Starts deleting the cache, whichever kind it is.
function Start-CacheDelete($cache) {
    if ($cache.Kind -eq 'node') {
        Invoke-Aws elasticache delete-replication-group --replication-group-id $CacheName | Out-Null
    } else {
        Invoke-Aws elasticache delete-serverless-cache --serverless-cache-name $CacheName | Out-Null
    }
}

# Waits until a cache that is being deleted is gone (a few minutes).
function Wait-CacheGone {
    for ($i = 0; $i -lt 60; $i++) {
        if (-not (Get-Cache)) { return }
        if ($i % 4 -eq 0) { Write-Host "   waiting for the old cache to be deleted..." }
        Start-Sleep -Seconds 15
    }
    throw "The old cache is still being deleted. Run this script again in a few minutes."
}

function Get-CacheSubnets {
    $vpcId = Get-DefaultVpcId
    return @((Invoke-Aws ec2 describe-subnets --filters "Name=vpc-id,Values=$vpcId" "Name=default-for-az,Values=true").Subnets |
        Sort-Object AvailabilityZone)
}

function New-ServerlessCache($dataSg) {
    $subnets = Get-CacheSubnets | Select-Object -First 2
    Invoke-Aws elasticache create-serverless-cache --serverless-cache-name $CacheName --engine valkey `
        --cache-usage-limits "DataStorage={Maximum=1,Unit=GB},ECPUPerSecond={Maximum=1000}" `
        --security-group-ids $dataSg.GroupId --subnet-ids $subnets.SubnetId `
        --tags "Key=project,Value=order-service" | Out-Null
    Write-Ok "serverless cache creation started"
}

# One small Valkey server, encrypted in transit like the serverless one (the app uses TLS).
# A "replication group" with one node, because only replication groups can have TLS.
function New-NodeCache($dataSg) {
    if (-not (Find-Aws elasticache describe-cache-subnet-groups --cache-subnet-group-name $CacheSubnetGroup)) {
        $subnets = Get-CacheSubnets
        Invoke-Aws elasticache create-cache-subnet-group --cache-subnet-group-name $CacheSubnetGroup `
            --cache-subnet-group-description "order-service cache" --subnet-ids $subnets.SubnetId `
            --tags "Key=project,Value=order-service" | Out-Null
        Write-Ok "subnet group $CacheSubnetGroup made (free)"
    }
    foreach ($type in $CacheNodeTypes) {
        $try = Invoke-AwsOrError elasticache create-replication-group --replication-group-id $CacheName `
            --replication-group-description "order-service cache" --engine valkey `
            --cache-node-type $type --num-cache-clusters 1 --transit-encryption-enabled `
            --cache-subnet-group-name $CacheSubnetGroup --security-group-ids $dataSg.GroupId `
            --tags "Key=project,Value=order-service"
        if ($try.Ok) { Write-Ok "node cache creation started ($type)"; return }
        if ($try.Error -notmatch 'InsufficientCacheClusterCapacity') { break }
        Write-Host "   AWS has no room for $type now, trying the next size..." -ForegroundColor Yellow
    }
    Write-Host ""
    Write-Host "STOPPED: AWS could not start the node cache:" -ForegroundColor Red
    Write-Host "   $($try.Error)"
    Write-Host "It is safe to copy this window's text to Claude: no passwords are shown."
    exit 1
}

function New-Cache {
    $want = Get-CacheType
    $old = Get-Cache
    if ($old) {
        if ($old.Status -eq 'create-failed') {
            Write-Host "   The cache from last time failed to start. Deleting it (it holds nothing), then making a new one." -ForegroundColor Yellow
            $permission = Show-CacheEvents $old.Kind $old.CreateTime
            Start-CacheDelete $old
            if ($permission -eq 'denied') { throw "The cache can't be made until your login may create VPC endpoints (see above)." }
            Wait-CacheGone
        } elseif ($old.Status -eq 'deleting') {
            Wait-CacheGone
        } elseif ($old.Kind -ne $want) {
            throw "A $($old.Kind) cache is there, but CACHE_TYPE says $want. Run stop-all.ps1 first, then this again."
        } else { Write-Ok "cache already there ($($old.Kind), $($old.Status))"; return }
    }
    $data = Get-SecurityGroup 'order-data-sg' (Get-DefaultVpcId)
    if (-not $data) { throw "order-data-sg not found. Run 1-network.ps1 first." }
    if ($want -eq 'node') { New-NodeCache $data } else { New-ServerlessCache $data }
}

# Waits until the cache is ready, then saves its address (new every time) in the secret.
# Stops at once if AWS says the cache failed, shows AWS's reason, and deletes the failed cache.
function Wait-Cache {
    $c = $null
    for ($i = 0; $i -lt 60; $i++) {
        $c = Get-Cache
        if (-not $c) { throw "The cache is not there (was it deleted?). Run this script again." }
        if ($c.Status -eq 'available') { break }
        if ($c.Status -eq 'create-failed') {
            Write-Host "   FAILED: AWS could not create the $($c.Kind) cache." -ForegroundColor Red
            $null = Show-CacheEvents $c.Kind $c.CreateTime
            Start-CacheDelete $c
            Write-Host "   The failed cache is being deleted (a failed cache costs nothing)." -ForegroundColor Yellow
            Write-Host "   The database and the Kafka server may still be RUNNING and using credits." -ForegroundColor Yellow
            Write-Host "   Copy this window's text to Claude. To stop everything meanwhile: stop-all.ps1" -ForegroundColor Yellow
            throw "The cache failed to start (AWS's reason is above)."
        }
        Write-Host "   cache status: $($c.Status)"
        Start-Sleep -Seconds 20
    }
    if ($c.Status -ne 'available') { throw "The cache is still not ready. Run this script again in a few minutes." }
    Set-AppSecretValues @{ REDIS_HOST = $c.Address; REDIS_PORT = "$($c.Port)" }
    Write-Ok "$($c.Kind) cache ready at $($c.Address); REDIS_HOST and REDIS_PORT saved"
}

function Remove-Cache {
    $c = Get-Cache
    if (-not $c) { Write-Ok "no cache"; return }
    if ($c.Status -eq 'deleting') { Write-Ok "cache already deleting"; return }
    Start-CacheDelete $c
    Write-Ok "$($c.Kind) cache deleting (it only held copies)"
}

# Sets how many copies of the app run: 1 to start it, 0 to stop it (costs nothing at 0).
function Set-AppCount([int]$count) {
    Invoke-Aws ecs update-service --cluster $ClusterName --service $AppName --desired-count $count `
        --force-new-deployment | Out-Null
}

# ----- which database the app uses -----
# Normally order-db. If db-rescue.ps1 had to make a copy in another zone (order-db-2, ...),
# it saves the copy's name in the secret as DB_INSTANCE_ID, and every script uses that.
$savedSecret = Find-Aws secretsmanager get-secret-value --secret-id $SecretName
if ($savedSecret) {
    $savedDbId = ($savedSecret.SecretString | ConvertFrom-Json).DB_INSTANCE_ID
    if ($savedDbId) { $DbId = $savedDbId }
}
Remove-Variable savedSecret, savedDbId -ErrorAction SilentlyContinue

# Databases of ours that are NOT the one in use (an old one left after db-rescue.ps1).
function Get-OldDatabases {
    $all = Find-Aws rds describe-db-instances
    return @($all.DBInstances) | Where-Object { $_.DBInstanceIdentifier -like 'order-db*' -and $_.DBInstanceIdentifier -ne $DbId }
}

# ---------------------------------------------------------------------------
# Milestone 21: talking to the app and to Meta over https
# ---------------------------------------------------------------------------
$GraphUrl = 'https://graph.facebook.com/v26.0'     # the same Meta API version as the app
if ($env:META_GRAPH_TEST_URL) { $GraphUrl = $env:META_GRAPH_TEST_URL }   # only to test the scripts
# Windows PowerShell 5.1 may still offer old TLS versions; AWS and Meta need TLS 1.2.
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

# The app's https address (API Gateway).
function Get-AppUrl {
    if ($env:ORDER_APP_TEST_URL) { return $env:ORDER_APP_TEST_URL }   # only to test the scripts
    $api = Get-Api
    if (-not $api) { throw "No https address yet. Run 7-app.ps1 first." }
    return $api.ApiEndpoint
}

# One https request. Returns Status (0 = no answer), Body (text) and Json (if the
# answer was JSON). Tokens go in a header or the body, so they are never printed.
function Invoke-Http($method, $uri, $body, $token, [switch]$Form) {
    $headers = @{}
    if ($token) { $headers['Authorization'] = "Bearer $token" }
    $request = @{ Uri = $uri; Method = $method; Headers = $headers; UseBasicParsing = $true; TimeoutSec = 30 }
    if ($null -ne $body) {
        if ($Form) { $request.Body = $body }
        else { $request.Body = ($body | ConvertTo-Json -Compress); $request.ContentType = 'application/json' }
    }
    $status = 0; $text = ''
    try {
        $r = Invoke-WebRequest @request
        $status = [int]$r.StatusCode; $text = "$($r.Content)"
    } catch {
        $response = $_.Exception.Response
        if ($response) { $status = [int]$response.StatusCode; $text = "$($_.ErrorDetails.Message)" }
        else { $text = "$($_.Exception.Message)" }
    }
    $json = $null
    try { if ($text.Trim().StartsWith('{') -or $text.Trim().StartsWith('[')) { $json = $text | ConvertFrom-Json } } catch { }
    return [pscustomobject]@{ Status = $status; Body = $text; Json = $json }
}

# Meta's own words when it says no (for example "Session has expired"). Never contains the token.
function Get-MetaError($answer) {
    if ($answer.Json.error.message) { return "$($answer.Json.error.message)" }
    return "status $($answer.Status) $($answer.Body)"
}

# Logs in to the app and returns the token (the password comes from the secret, never shown).
function Get-AppToken($url, $path, $username, $password) {
    $login = Invoke-Http POST "$url$path" @{ username = $username; password = $password }
    if ($login.Status -ne 200 -or -not $login.Json.accessToken) { throw "Login at $path failed (status $($login.Status))." }
    return $login.Json.accessToken
}
