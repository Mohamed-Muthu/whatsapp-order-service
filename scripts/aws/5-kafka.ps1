# Milestone 19, step 5: Kafka on a small server of its own (EC2).
# About $0.017 an hour while it runs (t4g.small; $0.028 if AWS only has t3.small);
# about $0.001 an hour while stopped (its disk).
#
# Amazon's Kafka service (MSK) is not on the Free plan, so we run the same
# apache/kafka image as compose.yaml on one t4g.small server:
#   2 vCPU (ARM, cheaper), 2 GB memory, 8 GB encrypted disk.
#   If AWS has no t4g.small free in any zone: t3.small (Intel, same size).
#   In order-data-sg: only the app (order-app-sg) can reach Kafka, on port 9092.
#   A public address only so it can download Docker and Kafka; no port is open
#   to the internet. While stopped it has no public address (and no cost for one).
#   An IAM role lets "6-kafka-check.ps1" look inside without SSH keys.
#
# Needs: steps 1 and 2. The database and the cache can be stopped or deleted.
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\5-kafka.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$vpcId = Get-DefaultVpcId
$data = Get-SecurityGroup 'order-data-sg' $vpcId
$app = Get-SecurityGroup 'order-app-sg' $vpcId
if (-not $data -or -not $app) { throw "Security groups not found. Run 1-network.ps1 first." }
Get-AppSecret | Out-Null   # stops here if step 2 was not done

# What we ask AWS for: one server, in the given subnet (zone).
function New-KafkaRequest($choice, $subnetId, $groupId, $userData) {
    return [ordered]@{
        # Amazon Linux 2023 (ARM or Intel to match the type), always the newest version.
        ImageId          = $choice.Image
        InstanceType     = $choice.Type
        MinCount         = 1
        MaxCount         = 1
        IamInstanceProfile = @{ Name = $KafkaRole }
        NetworkInterfaces = @(@{
            DeviceIndex              = 0
            SubnetId                 = $subnetId
            Groups                   = @($groupId)
            AssociatePublicIpAddress = $true
        })
        BlockDeviceMappings = @(@{
            DeviceName = '/dev/xvda'
            Ebs = @{ VolumeSize = 8; VolumeType = 'gp3'; Encrypted = $true; DeleteOnTermination = $true }
        })
        # "standard": if Kafka ever used a lot of CPU for a long time, it is
        # slowed down instead of AWS charging extra ("unlimited" is the default).
        CreditSpecification = @{ CpuCredits = 'standard' }
        # Only the newer, safer way to read the server's own details.
        MetadataOptions  = @{ HttpTokens = 'required'; HttpEndpoint = 'enabled' }
        UserData         = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($userData))
        TagSpecifications = @(@{
            ResourceType = 'instance'
            Tags = @(@{ Key = 'Name'; Value = $KafkaName }, @{ Key = 'project'; Value = 'order-service' })
        })
    }
}

Write-Step "Firewall: port 9092 for the app"
if (-not ($data.IpPermissions | Where-Object { $_.FromPort -eq 9092 })) {
    Invoke-Aws ec2 authorize-security-group-ingress --group-id $data.GroupId `
        --protocol tcp --port 9092 --source-group $app.GroupId | Out-Null
    Write-Ok "port 9092 open for order-app-sg only"
} else { Write-Ok "already there" }

Write-Step "Permission to look inside the server (IAM role $KafkaRole)"
if (-not (Find-Aws iam get-role --role-name $KafkaRole)) {
    $trust = '{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"ec2.amazonaws.com"},"Action":"sts:AssumeRole"}]}'
    $tmp = [System.IO.Path]::GetTempFileName()
    try {
        [System.IO.File]::WriteAllText($tmp, $trust)
        Invoke-Aws iam create-role --role-name $KafkaRole --assume-role-policy-document "file://$tmp" `
            --description "Order service Kafka server: lets Systems Manager run check commands" | Out-Null
    } finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
    Write-Ok "role created"
} else { Write-Ok "role already there" }
# Always (safe to repeat): a role from an earlier, interrupted run may lack it.
Invoke-Aws iam attach-role-policy --role-name $KafkaRole `
    --policy-arn arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore | Out-Null
Write-Ok "role has the Systems Manager permission"

$instanceProfile = Find-Aws iam get-instance-profile --instance-profile-name $KafkaRole
if (-not $instanceProfile) {
    Invoke-Aws iam create-instance-profile --instance-profile-name $KafkaRole | Out-Null
    $instanceProfile = Invoke-Aws iam get-instance-profile --instance-profile-name $KafkaRole
    Write-Ok "instance profile created"
} else { Write-Ok "instance profile already there" }
if (-not ($instanceProfile.InstanceProfile.Roles | Where-Object { $_.RoleName -eq $KafkaRole })) {
    Invoke-Aws iam add-role-to-instance-profile --instance-profile-name $KafkaRole --role-name $KafkaRole | Out-Null
    Write-Ok "role added to the instance profile; waiting 15 seconds for AWS to spread it"
    Start-Sleep -Seconds 15
} else { Write-Ok "role is in the instance profile" }

Write-Step "Kafka server $KafkaName"
$kafka = Get-KafkaInstance
if (-not $kafka) {
    # Try each zone (subnet) until one has a free t4g.small. Sometimes AWS has
    # none left in one zone for a while ("InsufficientInstanceCapacity").
    # The database's zone first, so Kafka sits next to it.
    $subnets = (Invoke-Aws ec2 describe-subnets --filters "Name=vpc-id,Values=$vpcId" "Name=default-for-az,Values=true").Subnets |
        Sort-Object AvailabilityZone
    $db = Find-Aws rds describe-db-instances --db-instance-identifier $DbId
    if ($db) {
        $dbZone = $db.DBInstances[0].AvailabilityZone
        $subnets = @($subnets | Where-Object { $_.AvailabilityZone -eq $dbZone }) +
                   @($subnets | Where-Object { $_.AvailabilityZone -ne $dbZone })
    }
    $userData = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot 'kafka-userdata.sh')).Replace("`r`n", "`n")

    # First choice t4g.small (ARM, cheaper). If no zone has one, t3.small
    # (Intel, same 2 vCPU and 2 GB, about twice the price). Both run the same
    # Kafka image, which is built for ARM and Intel.
    $choices = @(
        [pscustomobject]@{ Type = 't4g.small'; Image = 'resolve:ssm:/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-arm64' },
        [pscustomobject]@{ Type = 't3.small';  Image = 'resolve:ssm:/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64' }
    )
    # Ask AWS which of the two the Free plan allows in this account.
    $check = Invoke-AwsOrError ec2 describe-instance-types --instance-types t4g.small t3.small `
        --filters "Name=free-tier-eligible,Values=true"
    if ($check.Ok -and $check.Result.InstanceTypes) {
        $allowed = @($check.Result.InstanceTypes.InstanceType)
        $choices = @($choices | Where-Object { $allowed -contains $_.Type })
        Write-Ok "Free plan allows: $($allowed -join ', ')"
    } else {
        Write-Host "   (could not check the Free plan list; trying both types)"
    }

    $started = $null
    :types foreach ($choice in $choices) {
        foreach ($subnet in $subnets) {
            Write-Host "   trying $($choice.Type) in zone $($subnet.AvailabilityZone)..."
            $request = New-KafkaRequest $choice $subnet.SubnetId $data.GroupId $userData
            $tmp = [System.IO.Path]::GetTempFileName()
            try {
                [System.IO.File]::WriteAllText($tmp, ($request | ConvertTo-Json -Depth 6 -Compress))
                $attempt = Invoke-AwsOrError ec2 run-instances --cli-input-json "file://$tmp"
            } finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
            if ($attempt.Ok) { $started = $attempt.Result; break types }

            # AWS's own reason, shortened to its main sentence.
            $reason = ($attempt.Error -split "`n" | Where-Object { $_ -match 'error occurred' } | Select-Object -First 1)
            if (-not $reason) { $reason = $attempt.Error }
            $reason = ($reason -replace '^.*?An error occurred', 'An error occurred').Trim()
            Write-Host "      AWS: $reason" -ForegroundColor Yellow
            if ($attempt.Error -match 'InsufficientInstanceCapacity') {
                Write-Host "      -> none free there right now, trying the next zone" -ForegroundColor Yellow
            } elseif ($attempt.Error -match 'Unsupported') {
                Write-Host "      -> this zone doesn't offer $($choice.Type), trying the next zone" -ForegroundColor Yellow
            } else {
                throw "AWS refused to start the Kafka server (reason above)."
            }
        }
        Write-Host "   no zone had a $($choice.Type)." -ForegroundColor Yellow
    }
    if (-not $started) { throw "No zone in $env:AWS_REGION has a free t4g.small or t3.small right now. Try again in an hour." }
    $kafka = $started.Instances[0]
    Write-Ok "started $($kafka.InstanceId): $($kafka.InstanceType) in $($kafka.Placement.AvailabilityZone)"
} else { Write-Ok "already there: $($kafka.InstanceId) ($($kafka.State.Name))" }

if ($kafka.State.Name -in 'stopped', 'stopping') {
    Write-Host "   It is stopped. Start it with: powershell -ExecutionPolicy Bypass -File scripts\aws\kafka-start.ps1"
    exit 0
}

Write-Step "Waiting until the server runs (about 1 minute)..."
& aws ec2 wait instance-running --instance-ids $kafka.InstanceId
if ($LASTEXITCODE -ne 0) { throw "Still not running. Run this script again in a few minutes." }
$kafka = Get-KafkaInstance
Write-Ok "running, private address $($kafka.PrivateIpAddress)"

Write-Step "Saving the Kafka address in the secret"
Set-AppSecretValues @{ KAFKA_BOOTSTRAP_SERVERS = "$($kafka.PrivateIpAddress):9092" }
Write-Ok "KAFKA_BOOTSTRAP_SERVERS saved"

Write-Host "`nStep 5 done. Kafka needs about 3 more minutes to install itself."
Write-Host "Then check it: powershell -ExecutionPolicy Bypass -File scripts\aws\6-kafka-check.ps1"
