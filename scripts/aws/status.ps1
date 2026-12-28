# Milestone 18 (+19, 20): shows what exists right now, and roughly what it costs per hour.
# Run any time:  powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }

$perHour = 0.0
$me = Invoke-Aws sts get-caller-identity
Write-Step "Profile $env:AWS_PROFILE, account $($me.Account), region $env:AWS_REGION"

$vpcId = Get-DefaultVpcId
foreach ($name in 'order-app-sg', 'order-data-sg') {
    $sg = Get-SecurityGroup $name $vpcId
    if ($sg) { Write-Ok "$name  $($sg.GroupId)  (free)" } else { Write-Host "   -- ${name}: not there" }
}

$secret = Find-Aws secretsmanager get-secret-value --secret-id $SecretName
if ($secret) {
    $keys = ($secret.SecretString | ConvertFrom-Json).PSObject.Properties.Name
    Write-Ok "secret $SecretName  keys: $($keys -join ', ')  (about `$0.40 a month)"
    $perHour += 0.40 / 730
} else { Write-Host "   -- secret: not there" }

$db = Find-Aws rds describe-db-instances --db-instance-identifier $DbId
if ($db) {
    $d = $db.DBInstances[0]
    Write-Ok "database $DbId  status: $($d.DBInstanceStatus)  $($d.Endpoint.Address)"
    $perHour += 0.0036                                   # 20 GB disk, also while stopped
    if ($d.DBInstanceStatus -ne 'stopped') { $perHour += 0.021 }
} else { Write-Host "   -- database: not there" }
foreach ($old in Get-OldDatabases) {
    Write-Host "   OLD database $($old.DBInstanceIdentifier)  status: $($old.DBInstanceStatus)  (not used since db-rescue.ps1; delete it when you are sure)" -ForegroundColor Yellow
    $perHour += 0.0036
    if ($old.DBInstanceStatus -ne 'stopped') { $perHour += 0.021 }
}

$c = Get-Cache
if ($c) {
    Write-Ok "cache $CacheName ($($c.Kind) $($c.NodeType))  status: $($c.Status)  $($c.Address)"
    if ($c.Status -ne 'create-failed') { $perHour += @{ 'serverless' = 0.009; 'node' = 0.0168 }[$c.Kind] }
} else { Write-Host "   -- cache: not there (the next start-all.ps1 makes a $(Get-CacheType) one)" }

$kafka = Get-KafkaInstance
if ($kafka) {
    Write-Ok "Kafka server $KafkaName  $($kafka.InstanceId)  $($kafka.InstanceType)  state: $($kafka.State.Name)  $($kafka.PrivateIpAddress):9092"
    $serverPrice = @{ 't4g.small' = 0.0112; 't3.small' = 0.0224 }[$kafka.InstanceType]
    if (-not $serverPrice) { $serverPrice = 0.0224 }
    $perHour += 0.001                                    # 8 GB disk, also while stopped
    if ($kafka.State.Name -ne 'stopped') { $perHour += $serverPrice + 0.005 }   # server + public address
} else { Write-Host "   -- Kafka server: not there" }

$svc = Get-AppService
if ($svc) {
    $td = Find-Aws ecs describe-task-definition --task-definition $svc.taskDefinition
    $version = (@($td.taskDefinition.containerDefinitions)[0].image -split ':')[-1]
    Write-Ok "app $AppName  version: $version  running: $($svc.runningCount) of $($svc.desiredCount)  (about `$$AppPerHour an hour each)"
    $perHour += [Math]::Max($svc.runningCount, $svc.desiredCount) * $AppPerHour
} else { Write-Host "   -- app: not there" }

$api = Get-Api
if ($api) { Write-Ok "https address: $($api.ApiEndpoint)  (about `$1 per million requests)" } else { Write-Host "   -- https address: not there" }
if (Get-VpcLink) { Write-Ok "VPC link $LinkName  (free)" }
if (Find-Aws iam get-role --role-name order-github-deploy) { Write-Ok "GitHub deploy role order-github-deploy  (free)" }
if (Get-Namespace) {
    Write-Ok "address book $NamespaceName  (about `$0.50 a month)"
    $perHour += 0.50 / 730
}
$images = Find-Aws ecr describe-images --repository-name $RepoName
if ($images) {
    $gb = (@($images.imageDetails) | Measure-Object -Property imageSizeInBytes -Sum).Sum / 1GB
    Write-Ok ("images in ECR: {0}, {1:N2} GB  (`$0.10 per GB a month)" -f @($images.imageDetails).Count, $gb)
    $perHour += $gb * 0.10 / 730
}

Write-Host ("`nRough cost while it stays like this: about `${0:N3} an hour, `${1:N2} a day." -f $perHour, ($perHour * 24))
Write-Host "Your credits: https://settings.aws.com/billing"
