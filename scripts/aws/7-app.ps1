# Milestone 20, step 7: run the app on ECS Fargate, with an https address.
#
#   Internet --https--> API Gateway --VPC link--> app (Fargate) --> database, cache, Kafka
#
# What it makes (each only once; running it again reuses them):
#   log group   /ecs/order-app        the app's log, kept 7 days
#   IAM role    order-app-exec-role   lets ECS pull the image, write the log and
#                                     read ONLY our secret (to give it to the app)
#   firewall    order-link-sg         API Gateway's side; order-app-sg lets in
#                                     port 8080 from it, and from nothing else
#   Cloud Map   order.internal        private address book: the app's address is
#                                     written there each time it starts
#   ECS         order-cluster, order-app   one copy of the app (0.5 vCPU, 1 GB)
#   API Gateway order-api + order-link     the https address, with a speed limit
#
# Run (Windows cmd, from the order-service folder):
#   powershell -ExecutionPolicy Bypass -File scripts\aws\7-app.ps1          newest uploaded image
#   powershell -ExecutionPolicy Bypass -File scripts\aws\7-app.ps1 v2       a chosen version
# The same command puts a new version live later (after push-to-ecr.cmd v2).

param([string]$Tag)

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$account = Confirm-Account

# ---------------------------------------------------------------- checks
Write-Step "Checking what the app needs"
$vpcId = Get-DefaultVpcId
$appSg = Get-SecurityGroup 'order-app-sg' $vpcId
if (-not $appSg) { throw "order-app-sg not found. Run 1-network.ps1 first." }
$secretInfo = Find-Aws secretsmanager describe-secret --secret-id $SecretName
if (-not $secretInfo) { throw "Secret $SecretName not found. Run 2-secret.ps1 first." }
$values = Get-AppSecret
$missing = @($AppSecretKeys | Where-Object { -not $values.PSObject.Properties[$_] })
if ($missing.Count -gt 0) {
    throw "The secret has no $($missing -join ', ') yet. Run start-all.ps1 first (it creates the cache and saves its address)."
}
Write-Ok "secret has all $($AppSecretKeys.Count) settings"

$db = Find-Aws rds describe-db-instances --db-instance-identifier $DbId
if (-not $db) { throw "No database. Run 3-database.ps1 first." }
if ($db.DBInstances[0].DBInstanceStatus -ne 'available') {
    throw "The database is $($db.DBInstances[0].DBInstanceStatus). Run start-all.ps1 first: it starts the database, cache and Kafka."
}
$cache = Get-Cache
if (-not $cache -or $cache.Status -ne 'available') { throw "The cache is not ready. Run start-all.ps1 first." }
$kafka = Get-KafkaInstance
if (-not $kafka -or $kafka.State.Name -ne 'running') { throw "The Kafka server is not running. Run start-all.ps1 first." }
Write-Ok "database, cache and Kafka are running"

$images = Find-Aws ecr describe-images --repository-name $RepoName
$tagged = @($images.imageDetails) | Where-Object { $_.imageTags }
if (-not $tagged) { throw "No app image uploaded yet. Do step 0 first:  scripts\push-to-ecr.cmd v1" }
if ($Tag) {
    if (-not ($tagged | Where-Object { $_.imageTags -contains $Tag })) {
        throw "No image with version '$Tag'. Uploaded versions: $(($tagged | ForEach-Object { $_.imageTags }) -join ', ')"
    }
} else {
    $newest = $tagged | Sort-Object { [datetime]$_.imagePushedAt } | Select-Object -Last 1
    $Tag = @($newest.imageTags)[0]
}
$image = "$account.dkr.ecr.$env:AWS_REGION.amazonaws.com/${RepoName}:$Tag"
Write-Ok "image $RepoName`:$Tag"

# ---------------------------------------------------------------- log
Write-Step "The app's log ($LogGroup)"
$groups = Invoke-Aws logs describe-log-groups --log-group-name-prefix $LogGroup
if (-not (@($groups.logGroups) | Where-Object { $_.logGroupName -eq $LogGroup })) {
    Invoke-Aws logs create-log-group --log-group-name $LogGroup | Out-Null
    Write-Ok "created"
} else { Write-Ok "already there" }
# Logs cost money to keep; a week is plenty for practice.
Invoke-Aws logs put-retention-policy --log-group-name $LogGroup --retention-in-days 7 | Out-Null
Write-Ok "kept for 7 days"

# ---------------------------------------------------------------- permissions
Write-Step "Permissions (IAM role $ExecRole)"
# ECS's own helper role. AWS makes it by itself on most accounts, but not always on new ones.
if (-not (Find-Aws iam get-role --role-name AWSServiceRoleForECS)) {
    Invoke-Aws iam create-service-linked-role --aws-service-name ecs.amazonaws.com | Out-Null
    Write-Ok "ECS helper role created"
}
$role = Find-Aws iam get-role --role-name $ExecRole
if (-not $role) {
    $trust = @{
        Version   = '2012-10-17'
        Statement = @(@{ Effect = 'Allow'; Principal = @{ Service = 'ecs-tasks.amazonaws.com' }; Action = 'sts:AssumeRole' })
    }
    $tmp = [System.IO.Path]::GetTempFileName()
    try {
        [System.IO.File]::WriteAllText($tmp, ($trust | ConvertTo-Json -Depth 6 -Compress))
        Invoke-Aws iam create-role --role-name $ExecRole --assume-role-policy-document "file://$tmp" `
            --description "ECS: pull the order-service image, write its log, read its secret" | Out-Null
    } finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
    $role = Find-Aws iam get-role --role-name $ExecRole
    Write-Ok "role created"
    Start-Sleep -Seconds 10   # a new role takes a few seconds to be known everywhere in AWS
} else { Write-Ok "role already there" }
# Always (safe to repeat): AWS's standard "pull image + write log" permission ...
Invoke-Aws iam attach-role-policy --role-name $ExecRole `
    --policy-arn arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy | Out-Null
# ... plus reading exactly ONE secret: ours. Not any other secret in the account.
$readSecret = @{
    Version   = '2012-10-17'
    Statement = @(@{ Effect = 'Allow'; Action = 'secretsmanager:GetSecretValue'; Resource = $secretInfo.ARN })
}
$tmp = [System.IO.Path]::GetTempFileName()
try {
    [System.IO.File]::WriteAllText($tmp, ($readSecret | ConvertTo-Json -Depth 6 -Compress))
    Invoke-Aws iam put-role-policy --role-name $ExecRole --policy-name read-app-secret --policy-document "file://$tmp" | Out-Null
} finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
Write-Ok "may pull the image, write the log and read $SecretName (nothing else)"

# ---------------------------------------------------------------- network
Write-Step "Firewalls"
$subnetIds = Get-DefaultSubnetIds $vpcId
$linkSg = Get-SecurityGroup $LinkSgName $vpcId
if (-not $linkSg) {
    Invoke-Aws ec2 create-security-group --group-name $LinkSgName --vpc-id $vpcId `
        --description "Order service: API Gateway VPC link (Milestone 20)" | Out-Null
    $linkSg = Get-SecurityGroup $LinkSgName $vpcId
    Write-Ok "$LinkSgName created $($linkSg.GroupId)"
} else { Write-Ok "$LinkSgName already there" }
$appSg = Get-SecurityGroup 'order-app-sg' $vpcId
if (-not (@($appSg.IpPermissions) | Where-Object { $_.FromPort -eq 8080 })) {
    Invoke-Aws ec2 authorize-security-group-ingress --group-id $appSg.GroupId `
        --protocol tcp --port 8080 --source-group $linkSg.GroupId | Out-Null
    Write-Ok "order-app-sg: port 8080 open for API Gateway only"
} else { Write-Ok "order-app-sg: port 8080 rule already there" }

# ---------------------------------------------------------------- address book
Write-Step "Private address book (Cloud Map $NamespaceName)"
$ns = Get-Namespace
if (-not $ns) {
    $op = Invoke-Aws servicediscovery create-private-dns-namespace --name $NamespaceName --vpc $vpcId `
        --description "Order service (Milestone 20)"
    for ($i = 0; $i -lt 40; $i++) {
        $state = (Invoke-Aws servicediscovery get-operation --operation-id $op.OperationId).Operation
        if ($state.Status -in 'SUCCESS', 'FAIL') { break }
        Start-Sleep -Seconds 5
    }
    if ($state.Status -ne 'SUCCESS') { throw "Could not create $NamespaceName ($($state.Status) $($state.ErrorMessage))." }
    $ns = Get-Namespace
    Write-Ok "created"
} else { Write-Ok "already there" }
$discovery = Get-DiscoveryService $ns.Id
if (-not $discovery) {
    # SRV records hold address AND port, which API Gateway needs.
    $made = Invoke-AwsJson servicediscovery create-service @{
        Name                    = $AppName
        NamespaceId             = $ns.Id
        DnsConfig               = @{ RoutingPolicy = 'MULTIVALUE'; DnsRecords = @(@{ Type = 'SRV'; TTL = 10 }) }
        HealthCheckCustomConfig = @{ FailureThreshold = 1 }
    }
    $discovery = $made.Service
    Write-Ok "entry $AppName created"
} else { Write-Ok "entry $AppName already there" }

# ---------------------------------------------------------------- the app
Write-Step "The app on ECS Fargate"
Invoke-Aws ecs create-cluster --cluster-name $ClusterName | Out-Null   # gives the existing one if there
Write-Ok "cluster $ClusterName"

$secrets = foreach ($key in $AppSecretKeys) { @{ name = $key; valueFrom = "$($secretInfo.ARN):${key}::" } }
$taskDef = [ordered]@{
    family                  = $AppName
    networkMode             = 'awsvpc'
    requiresCompatibilities = [string[]]@('FARGATE')
    cpu                     = '512'     # half a processor
    memory                  = '1024'    # 1 GB; Java uses up to 75% (see the Dockerfile)
    runtimePlatform         = @{ cpuArchitecture = 'X86_64'; operatingSystemFamily = 'LINUX' }
    executionRoleArn        = $role.Role.Arn
    containerDefinitions    = @([ordered]@{
        name             = 'app'
        image            = $image
        essential        = $true
        portMappings     = @(@{ containerPort = 8080; protocol = 'tcp' })
        environment      = @(@{ name = 'SPRING_PROFILES_ACTIVE'; value = 'aws' })
        # Only the NAMES of the settings and where to find them: ECS reads the
        # values from the secret when the app starts. No password is in here.
        secrets          = @($secrets)
        stopTimeout      = 30       # time for the graceful shutdown (Milestone 16)
        logConfiguration = @{
            logDriver = 'awslogs'
            options   = @{ 'awslogs-group' = $LogGroup; 'awslogs-region' = $env:AWS_REGION; 'awslogs-stream-prefix' = 'app' }
        }
    })
}
$registered = Invoke-AwsJson ecs register-task-definition $taskDef
$taskDefArn = $registered.taskDefinition.taskDefinitionArn
Write-Ok "task definition $AppName revision $($registered.taskDefinition.revision) ($RepoName`:$Tag)"

$svc = Get-AppService
if ($svc) {
    Invoke-Aws ecs update-service --cluster $ClusterName --service $AppName --task-definition $taskDefArn `
        --desired-count 1 --force-new-deployment | Out-Null
    Write-Ok "service ${AppName}: switching to $RepoName`:$Tag"
} else {
    Invoke-AwsJson ecs create-service ([ordered]@{
        cluster              = $ClusterName
        serviceName          = $AppName
        taskDefinition       = $taskDefArn
        desiredCount         = 1
        launchType           = 'FARGATE'
        networkConfiguration = @{ awsvpcConfiguration = @{
            subnets        = $subnetIds          # all zones: ECS picks one that has room
            securityGroups = [string[]]@($appSg.GroupId)
            assignPublicIp = 'ENABLED'           # to download the image; the firewall still lets nothing in
        } }
        serviceRegistries    = @(@{ registryArn = $discovery.Arn; containerName = 'app'; containerPort = 8080 })
        deploymentConfiguration = @{
            minimumHealthyPercent    = 100       # the old version runs until the new one is up
            maximumPercent           = 200
            deploymentCircuitBreaker = @{ enable = $true; rollback = $true }   # a version that keeps crashing is stopped
        }
    }) | Out-Null
    Write-Ok "service $AppName created"
}

# ---------------------------------------------------------------- https address
Write-Step "The https address (API Gateway)"
$link = Get-VpcLink
if (-not $link) {
    $link = Invoke-Aws apigatewayv2 create-vpc-link --name $LinkName --subnet-ids $subnetIds --security-group-ids $linkSg.GroupId
    Write-Ok "VPC link created"
}
for ($i = 0; $i -lt 60; $i++) {
    $link = Invoke-Aws apigatewayv2 get-vpc-link --vpc-link-id $link.VpcLinkId
    if ($link.VpcLinkStatus -ne 'PENDING') { break }
    if ($i -eq 0) { Write-Host "   VPC link getting ready (2 to 5 minutes the first time)..." }
    Start-Sleep -Seconds 10
}
if ($link.VpcLinkStatus -ne 'AVAILABLE') { throw "VPC link is $($link.VpcLinkStatus): $($link.VpcLinkStatusMessage)" }
Write-Ok "VPC link ready"

$api = Get-Api
if (-not $api) {
    $api = Invoke-Aws apigatewayv2 create-api --name $ApiName --protocol-type HTTP --description "Order service (Milestone 20)"
    Write-Ok "API created"
} else { Write-Ok "API already there" }
$integration = @((Invoke-Aws apigatewayv2 get-integrations --api-id $api.ApiId).Items) | Select-Object -First 1
if (-not $integration) {
    $integration = Invoke-AwsJson apigatewayv2 create-integration @{
        ApiId                = $api.ApiId
        IntegrationType      = 'HTTP_PROXY'
        IntegrationMethod    = 'ANY'
        ConnectionType       = 'VPC_LINK'
        ConnectionId         = $link.VpcLinkId
        IntegrationUri       = $discovery.Arn     # "ask the address book where order-app is"
        PayloadFormatVersion = '1.0'
        TimeoutInMillis      = 29000
    }
}
if (-not (@((Invoke-Aws apigatewayv2 get-routes --api-id $api.ApiId).Items) | Where-Object { $_.RouteKey -eq '$default' })) {
    # '$default' = every path and method goes to the app; Spring Security decides who may do what.
    Invoke-Aws apigatewayv2 create-route --api-id $api.ApiId --route-key '$default' --target "integrations/$($integration.IntegrationId)" | Out-Null
}
if (-not (@((Invoke-Aws apigatewayv2 get-stages --api-id $api.ApiId).Items) | Where-Object { $_.StageName -eq '$default' })) {
    # Speed limit: at most 20 requests a second (bursts of 50). Someone hammering the
    # address gets "429 Too Many Requests" instead of using up your credits.
    Invoke-Aws apigatewayv2 create-stage --api-id $api.ApiId --stage-name '$default' --auto-deploy `
        --default-route-settings "ThrottlingBurstLimit=50,ThrottlingRateLimit=20" | Out-Null
}
Write-Ok "https address: $($api.ApiEndpoint)"

# ---------------------------------------------------------------- wait
if (-not (Wait-AppReady)) {
    Write-Host ""
    Write-Host "FAILED: the app did not start. The reasons are above. Copy this window's text to Claude (it holds no passwords)." -ForegroundColor Red
    Write-Host "If an older version was running, ECS goes back to it by itself. To stop everything meanwhile: stop-all.ps1"
    exit 1
}
Write-Ok "the app runs ($RepoName`:$Tag)"
Write-Host "`nStep 7 done. Next: powershell -ExecutionPolicy Bypass -File scripts\aws\8-app-check.ps1"
