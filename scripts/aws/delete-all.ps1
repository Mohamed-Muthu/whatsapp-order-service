# Milestone 18: deletes EVERYTHING the scripts made, so it costs nothing more.
# The database's data is gone for good (no final backup). The default VPC stays (free).
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\delete-all.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }

Write-Host "This deletes the app, its https address and uploaded images, the database (all its data),"
Write-Host "the cache, the Kafka server (all its events), the secret and the security groups"
Write-Host "in the account below. Check the number: it must be your NEW shop account."
$null = Confirm-Account -TypeAccount

Write-Step "https address (API Gateway)"
$api = Get-Api
if ($api) { Invoke-Aws apigatewayv2 delete-api --api-id $api.ApiId | Out-Null; Write-Ok "deleted" } else { Write-Ok "not there" }
$link = Get-VpcLink
if ($link) {
    Invoke-Aws apigatewayv2 delete-vpc-link --vpc-link-id $link.VpcLinkId | Out-Null
    Write-Ok "VPC link deleting (its firewall is deleted at the end)"
}

Write-Step "The app (ECS)"
if (Get-AppService) {
    Set-AppCount 0
    Invoke-Aws ecs delete-service --cluster $ClusterName --service $AppName --force | Out-Null
    Write-Host "   waiting until it is gone (1 to 3 minutes)..."
    & aws ecs wait services-inactive --cluster $ClusterName --services $AppName
    Write-Ok "service deleted"
} else { Write-Ok "service not there" }
$clusters = Find-Aws ecs describe-clusters --clusters $ClusterName
if (@($clusters.clusters) | Where-Object { $_.status -eq 'ACTIVE' }) {
    Invoke-Aws ecs delete-cluster --cluster $ClusterName | Out-Null
    Write-Ok "cluster deleted"
}
# Old task definitions are only free text (no cost); they stay as a record.

Write-Step "Address book (Cloud Map)"
$ns = Get-Namespace
if ($ns) {
    $discovery = Get-DiscoveryService $ns.Id
    if ($discovery) {
        for ($i = 0; $i -lt 18; $i++) {      # ECS takes a moment to remove the app's entry
            $attempt = Invoke-AwsOrError servicediscovery delete-service --id $discovery.Id
            if ($attempt.Ok) { break }
            Start-Sleep -Seconds 10
        }
        if (-not $attempt.Ok) { Write-Host $attempt.Error; throw "Could not delete the address book entry. Run delete-all.ps1 again in a few minutes." }
    }
    Invoke-Aws servicediscovery delete-namespace --id $ns.Id | Out-Null
    Write-Ok "deleting"
} else { Write-Ok "not there" }

Write-Step "The app's role, log and images"
if (Find-Aws iam get-role --role-name $ExecRole) {
    Find-Aws iam delete-role-policy --role-name $ExecRole --policy-name read-app-secret | Out-Null
    Find-Aws iam detach-role-policy --role-name $ExecRole `
        --policy-arn arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy | Out-Null
    Invoke-Aws iam delete-role --role-name $ExecRole | Out-Null
}
Write-Ok "role deleted"
if (@((Invoke-Aws logs describe-log-groups --log-group-name-prefix $LogGroup).logGroups) | Where-Object { $_.logGroupName -eq $LogGroup }) {
    Invoke-Aws logs delete-log-group --log-group-name $LogGroup | Out-Null
}
Write-Ok "log deleted"
if (Find-Aws ecr describe-repositories --repository-names $RepoName) {
    Invoke-Aws ecr delete-repository --repository-name $RepoName --force | Out-Null
}
Write-Ok "images deleted (push-to-ecr.cmd makes the repository again)"

Write-Step "Cache"
Remove-Cache

Write-Step "Database"
# The one in use, and an old one that db-rescue.ps1 may have left.
$ids = @(@(Get-OldDatabases) | ForEach-Object { $_.DBInstanceIdentifier })
if (Find-Aws rds describe-db-instances --db-instance-identifier $DbId) { $ids += $DbId }
foreach ($id in $ids) {
    Invoke-Aws rds delete-db-instance --db-instance-identifier $id `
        --skip-final-snapshot --delete-automated-backups | Out-Null
    Write-Host "   waiting until $id is gone (about 5 to 10 minutes)..."
    & aws rds wait db-instance-deleted --db-instance-identifier $id
    Write-Ok "$id deleted"
}
if ($ids.Count -eq 0) { Write-Ok "not there" }

Write-Step "Kafka server"
$kafka = Get-KafkaInstance
if ($kafka) {
    Invoke-Aws ec2 terminate-instances --instance-ids $kafka.InstanceId | Out-Null
    Write-Host "   waiting until it is gone (about 1 minute)..."
    & aws ec2 wait instance-terminated --instance-ids $kafka.InstanceId
    Write-Ok "deleted (with its disk)"
} else { Write-Ok "not there" }

Write-Step "GitHub's deploy role (Milestone 23)"
if (Find-Aws iam get-role --role-name order-github-deploy) {
    Find-Aws iam delete-role-policy --role-name order-github-deploy --policy-name deploy-order-app | Out-Null
    Invoke-Aws iam delete-role --role-name order-github-deploy | Out-Null
}
$oidc = "arn:aws:iam::$((Invoke-Aws sts get-caller-identity).Account):oidc-provider/token.actions.githubusercontent.com"
if (Find-Aws iam get-open-id-connect-provider --open-id-connect-provider-arn $oidc) {
    Invoke-Aws iam delete-open-id-connect-provider --open-id-connect-provider-arn $oidc | Out-Null
}
Write-Ok "deleted (GitHub can no longer deploy; the workflow still runs the tests)"

Write-Step "Kafka server's IAM role"
if (Find-Aws iam get-instance-profile --instance-profile-name $KafkaRole) {
    Find-Aws iam remove-role-from-instance-profile --instance-profile-name $KafkaRole --role-name $KafkaRole | Out-Null
    Invoke-Aws iam delete-instance-profile --instance-profile-name $KafkaRole | Out-Null
}
if (Find-Aws iam get-role --role-name $KafkaRole) {
    Find-Aws iam detach-role-policy --role-name $KafkaRole `
        --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore | Out-Null
    Invoke-Aws iam delete-role --role-name $KafkaRole | Out-Null
}
Write-Ok "deleted"

Write-Step "Waiting for the cache to be gone"
for ($i = 0; $i -lt 60; $i++) {
    if (-not (Get-Cache)) { break }
    Start-Sleep -Seconds 20
}
if (Find-Aws elasticache describe-cache-subnet-groups --cache-subnet-group-name $CacheSubnetGroup) {
    Invoke-Aws elasticache delete-cache-subnet-group --cache-subnet-group-name $CacheSubnetGroup | Out-Null
}
Write-Ok "deleted"

Write-Step "Security groups"
$vpcId = Get-DefaultVpcId
# data first (it points at app), app next (it points at the link). The app's and the
# VPC link's network cards take a few minutes to disappear, so each is retried.
foreach ($name in 'order-data-sg', 'order-app-sg', $LinkSgName) {
    $sg = Get-SecurityGroup $name $vpcId
    if (-not $sg) { Write-Ok "$name not there"; continue }
    for ($i = 0; $i -lt 40; $i++) {
        $attempt = Invoke-AwsOrError ec2 delete-security-group --group-id $sg.GroupId
        if ($attempt.Ok -or $attempt.Error -notmatch 'DependencyViolation') { break }
        if ($i -eq 0) { Write-Host "   $name is still in use by a network card that is going away, waiting (up to 10 minutes)..." }
        Start-Sleep -Seconds 15
    }
    if (-not $attempt.Ok) { Write-Host $attempt.Error; throw "Could not delete $name. Run delete-all.ps1 again in 10 minutes." }
    Write-Ok "$name deleted"
}

Write-Step "Secret"
if (Find-Aws secretsmanager describe-secret --secret-id $SecretName) {
    # Normally AWS keeps a deleted secret 7 to 30 days in case of mistakes.
    # We skip that so the same name can be used again straight away.
    Invoke-Aws secretsmanager delete-secret --secret-id $SecretName --force-delete-without-recovery | Out-Null
    Write-Ok "deleted"
} else { Write-Ok "not there" }

Write-Host "`nAll deleted. Check: powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1"
