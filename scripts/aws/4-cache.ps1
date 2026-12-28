# Milestone 18, step 4: the Valkey cache on Amazon ElastiCache, "serverless"
# (from about $0.009 an hour; see docs/MILESTONES.md).
#
# Serverless means no server size to choose: AWS charges for the data stored
# (at least 100 MB) and the work done. We set limits (1 GB, 1000 work units a
# second) so a bug can never run up a big bill.
# Valkey speaks the same language as Redis, so the app needs no changes.
#
# Milestone 22: if the serverless cache keeps failing, a small "node" cache
# (one cache.t4g.micro server, $0.016 an hour) can be used instead:
#   powershell -ExecutionPolicy Bypass -File scripts\aws\4-cache.ps1 node
# The choice is remembered (CACHE_TYPE in the secret), so start-all.ps1 makes
# the same kind every time. Back to serverless: 4-cache.ps1 serverless
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\4-cache.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

Get-AppSecret | Out-Null   # stops here if step 2 was not done

$choice = "$($args[0])".ToLower()
if ($choice -and $choice -notin 'node', 'serverless') { throw "Unknown cache kind '$choice'. Use: 4-cache.ps1 node  or  4-cache.ps1 serverless" }
if ($choice -and $choice -ne (Get-CacheType)) {
    $old = Get-Cache
    if ($old -and $old.Status -ne 'deleting' -and $old.Status -ne 'create-failed') {
        throw "A $($old.Kind) cache is running. Run stop-all.ps1 first, then this again."
    }
    Set-AppSecretValues @{ CACHE_TYPE = $choice }
    Write-Ok "from now on the cache is the $choice kind (saved as CACHE_TYPE)"
}

Write-Step "Cache $CacheName ($(Get-CacheType))"
New-Cache

Write-Step "Waiting until it is ready (a few minutes)..."
Wait-Cache

Write-Host "`nStep 4 done. Check everything: powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1"
