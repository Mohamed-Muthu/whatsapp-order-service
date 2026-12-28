# Milestone 23: let GitHub Actions put new versions on AWS, without any AWS password in GitHub.
#
# How it works ("OIDC"): for each run, GitHub hands the workflow a short signed note saying
# "this is repository X, branch main". AWS checks GitHub's signature and, only if X and the
# branch match, lends the workflow a role for up to an hour. There is no key to steal or leak.
#
# What it makes (free; running it again updates them):
#   OIDC provider  token.actions.githubusercontent.com   AWS learns to trust GitHub's signature
#   IAM role       order-github-deploy                    usable ONLY by your repository's main branch
#                  allowed: upload images to ECR order-service, register a new app version,
#                  switch the order-app service to it, read the https address. Nothing else:
#                  it cannot start the database, Kafka or the cache, or read the secret.
#
# GitHub names the repository in that note in one of two ways:
#   older repositories:                  repo:OWNER/REPO:ref:refs/heads/main
#   repositories made after 15 July 2026: repo:OWNER@OWNER-ID/REPO@REPO-ID:ref:refs/heads/main
# The IDs are numbers that never change, even if a name is renamed or reused. This script looks
# them up on GitHub (no login needed) and trusts both forms, so it works for either repository.
#
# Run (Windows cmd, from the order-service folder, which is your git folder):
#   powershell -ExecutionPolicy Bypass -File scripts\aws\11-github.ps1
#   powershell -ExecutionPolicy Bypass -File scripts\aws\11-github.ps1 owner/repository   (another repository)
#   ... 11-github.ps1 -RepoId 123456789     (a PRIVATE repository's ID, if you want it pinned too;
#                                            the first GitHub run prints it in its summary)

param([string]$Repo, [string]$RepoId)

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$account = Confirm-Account

$GitHubHost = 'token.actions.githubusercontent.com'
$DeployRole = 'order-github-deploy'

# ---------------------------------------------------------------- which repository
Write-Step "Your GitHub repository"
if (-not $Repo) {
    $origin = (& git remote get-url origin 2>$null | Out-String).Trim()
    if ($origin -match 'github\.com[:/]([^/]+)/([^/]+?)(\.git)?$') { $Repo = "$($Matches[1])/$($Matches[2])" }
}
if ($Repo -notmatch '^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$') {
    throw "Could not tell your GitHub repository. Run this from your git folder, or add it: 11-github.ps1 owner/repository"
}
$owner, $name = $Repo -split '/'

# The IDs, from GitHub's public API (no login). The owner's ID is always public. The repository's
# ID is public only for a public repository; for a private one, only its owner's ID can be pinned
# here, which is enough: only that account can make a repository under it.
$api = if ($env:GITHUB_API_TEST_URL) { $env:GITHUB_API_TEST_URL } else { 'https://api.github.com' }
try {
    $user = Invoke-RestMethod -Uri "$api/users/$owner" -Headers @{ Accept = 'application/vnd.github+json' } -TimeoutSec 20
} catch {
    throw "Could not look up '$owner' on GitHub ($($_.Exception.Message)). Check the name and your internet, then run this again."
}
$owner = $user.login            # GitHub's exact spelling (upper/lower case matters to AWS)
$ownerId = "$($user.id)"
try {
    $found = Invoke-RestMethod -Uri "$api/repos/$owner/$name" -Headers @{ Accept = 'application/vnd.github+json' } -TimeoutSec 20
    $name = $found.name
    $RepoId = "$($found.id)"
    Write-Ok "$owner/$name  (public; account ID $ownerId, repository ID $RepoId)"
} catch {
    if ($RepoId -and $RepoId -notmatch '^[0-9]+$') { throw "-RepoId must be a number, like 123456789" }
    if ($RepoId) { Write-Ok "$owner/$name  (account ID $ownerId, repository ID $RepoId as you gave it)" }
    else { Write-Ok "$owner/$name  (private, so GitHub shows only your account ID: $ownerId)" }
}
$Repo = "$owner/$name"
$idForm = if ($RepoId) { "repo:$owner@$ownerId/$name@${RepoId}:ref:refs/heads/main" } else { "repo:$owner@$ownerId/$name@*:ref:refs/heads/main" }
$subjects = [string[]]@("repo:${Repo}:ref:refs/heads/main", $idForm)
Write-Ok "only its main branch may deploy:"
foreach ($sub in $subjects) { Write-Host "      $sub" }

# ---------------------------------------------------------------- OIDC provider
Write-Step "AWS trusts GitHub's signature (OIDC provider)"
$providerArn = "arn:aws:iam::${account}:oidc-provider/$GitHubHost"
if (Find-Aws iam get-open-id-connect-provider --open-id-connect-provider-arn $providerArn) {
    Write-Ok "already there"
} else {
    Invoke-Aws iam create-open-id-connect-provider --url "https://$GitHubHost" --client-id-list sts.amazonaws.com `
        --tags "Key=project,Value=order-service" | Out-Null
    Write-Ok "made"
}

# ---------------------------------------------------------------- the role
Write-Step "Role $DeployRole"
$trust = @{
    Version   = '2012-10-17'
    Statement = @(@{
        Effect    = 'Allow'
        Principal = @{ Federated = $providerArn }
        Action    = 'sts:AssumeRoleWithWebIdentity'
        Condition = @{
            StringEquals = @{ "${GitHubHost}:aud" = 'sts.amazonaws.com' }
            # This repository's main branch, in either of GitHub's two forms. "*" (only when the
            # repository is private and its ID wasn't given) stands for the repository ID, under
            # YOUR account's ID and with this exact name.
            StringLike   = @{ "${GitHubHost}:sub" = $subjects }
        }
    })
}
$region = $env:AWS_REGION
$allowed = @{
    Version   = '2012-10-17'
    Statement = @(
        @{ Sid = 'EcrLogin'; Effect = 'Allow'; Action = [string[]]@('ecr:GetAuthorizationToken'); Resource = '*' },
        @{ Sid = 'EcrPushOurRepository'; Effect = 'Allow'
           Action = [string[]]@('ecr:BatchCheckLayerAvailability', 'ecr:InitiateLayerUpload', 'ecr:UploadLayerPart',
                                'ecr:CompleteLayerUpload', 'ecr:PutImage', 'ecr:BatchGetImage', 'ecr:DescribeImages')
           Resource = "arn:aws:ecr:${region}:${account}:repository/$RepoName" },
        @{ Sid = 'NewAppVersion'; Effect = 'Allow'
           Action = [string[]]@('ecs:DescribeTaskDefinition', 'ecs:RegisterTaskDefinition'); Resource = '*' },
        @{ Sid = 'SwitchOurService'; Effect = 'Allow'
           Action = [string[]]@('ecs:DescribeServices', 'ecs:UpdateService')
           Resource = "arn:aws:ecs:${region}:${account}:service/$ClusterName/$AppName" },
        @{ Sid = 'GiveTheAppItsRole'; Effect = 'Allow'; Action = [string[]]@('iam:PassRole')
           Resource = "arn:aws:iam::${account}:role/$ExecRole"
           Condition = @{ StringEquals = @{ 'iam:PassedToService' = 'ecs-tasks.amazonaws.com' } } },
        @{ Sid = 'ReadTheHttpsAddress'; Effect = 'Allow'; Action = [string[]]@('apigateway:GET')
           Resource = "arn:aws:apigateway:${region}::/apis" }
    )
}
$tmp = [System.IO.Path]::GetTempFileName()
try {
    [System.IO.File]::WriteAllText($tmp, ($trust | ConvertTo-Json -Depth 10))
    if (Find-Aws iam get-role --role-name $DeployRole) {
        Invoke-Aws iam update-assume-role-policy --role-name $DeployRole --policy-document "file://$tmp" | Out-Null
        Write-Ok "already there; who may use it is updated"
    } else {
        Invoke-Aws iam create-role --role-name $DeployRole --assume-role-policy-document "file://$tmp" `
            --max-session-duration 3600 --description "GitHub Actions of $Repo (main) deploys the order-service" `
            --tags "Key=project,Value=order-service" | Out-Null
        Write-Ok "made"
    }
    [System.IO.File]::WriteAllText($tmp, ($allowed | ConvertTo-Json -Depth 10))
    Invoke-Aws iam put-role-policy --role-name $DeployRole --policy-name deploy-order-app --policy-document "file://$tmp" | Out-Null
    Write-Ok "allowed: ECR $RepoName, a new version of $AppName, the https address. Nothing else."
} finally { Remove-Item $tmp -ErrorAction SilentlyContinue }

$roleArn = "arn:aws:iam::${account}:role/$DeployRole"
Write-Host ""
Write-Host "Done. Now tell GitHub which role to use (not a secret: it only works for $Repo main):" -ForegroundColor Green
Write-Host "   1. Open https://github.com/$Repo/settings/variables/actions"
Write-Host "   2. New repository variable.  Name: AWS_ROLE_ARN   Value:"
Write-Host "      $roleArn"
Write-Host "   3. Add variable. The next push to main deploys."
