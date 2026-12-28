# Milestone 19: starts the stopped Kafka server again (about 2 minutes until Kafka answers).
# Same disk, same private address, so the address in the secret stays right.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\kafka-start.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

Write-Step "Starting the Kafka server..."
Start-Kafka
Wait-Kafka
Write-Host "Check it with 6-kafka-check.ps1"
