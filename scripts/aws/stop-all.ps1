# Milestone 20: stops EVERYTHING that costs money by the hour, keeping all data.
#   app        set to 0 copies (Fargate costs nothing at 0; it comes back with start-all)
#   Kafka      stopped (disk and events kept)
#   database   stopped (data kept; AWS starts it again by itself after 7 days!)
#   cache      deleted (it only held copies; start-all makes a new one)
# Left as they are, because they cost (almost) nothing: firewalls, secret, image,
# https address, VPC link, address book, log. About $0.15 a day in total.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\stop-all.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

# The app first, so it doesn't fill its log with "database gone" errors.
Write-Step "1. The app"
$svc = Get-AppService
if ($svc -and $svc.desiredCount -gt 0) {
    Set-AppCount 0
    for ($i = 0; $i -lt 30; $i++) {
        $svc = Get-AppService
        if ($svc.runningCount -eq 0) { break }
        Start-Sleep -Seconds 10
    }
    if ($svc.runningCount -ne 0) { throw "The app is still running after 5 minutes. Run stop-all.ps1 again." }
    Write-Ok "app stopped (0 copies)"
} elseif ($svc) { Write-Ok "app already stopped" } else { Write-Ok "no app" }

Write-Step "2. Kafka server, database and cache"
Stop-Kafka
Stop-Database
Remove-Cache

Write-Step "3. Waiting for the Kafka server to stop (about 1 minute)"
$kafka = Get-KafkaInstance
if ($kafka) { & aws ec2 wait instance-stopped --instance-ids $kafka.InstanceId }
Write-Ok "done. The database and cache finish stopping by themselves in a few minutes."

Write-Host "`nCheck: powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1"
Write-Host "Remember: AWS starts a stopped database again after 7 days. Run stop-all.ps1 again then."
