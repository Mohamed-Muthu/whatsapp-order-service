# Milestone 19: stops the Kafka server to save credits.
# While stopped you pay only for its 8 GB disk (about $0.001 an hour).
# Kept: the disk, so all topics and unread events, and the private address.
# Lost while stopped: nothing is stored, but the app (Milestone 20) can't send
# events, so WhatsApp status updates made meanwhile are not sent.
# Unlike a database, a stopped EC2 server stays stopped until you start it.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\kafka-stop.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

Write-Step "Stopping the Kafka server..."
Stop-Kafka
$kafka = Get-KafkaInstance
if ($kafka) { & aws ec2 wait instance-stopped --instance-ids $kafka.InstanceId }
Write-Ok "stopped. Start it again with kafka-start.ps1"
