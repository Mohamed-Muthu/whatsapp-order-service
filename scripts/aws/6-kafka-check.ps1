# Milestone 19, step 6: look inside the Kafka server and test Kafka (free).
#
# AWS Systems Manager runs a few commands on the server for us. No SSH key
# and no open port are needed. The commands:
# (see kafka-check.sh):
#   1. is the Kafka container there?
#   2. wait up to 2 minutes until Kafka answers
#   3. create a test topic "setup-check" (if it isn't there yet)
#   4. write one new message, with the time and a random number
#   5. read the topic back: "OK" only if THAT message comes back
# If something is wrong it shows the container state and Kafka's last log lines.
#
# Run:  powershell -ExecutionPolicy Bypass -File scripts\aws\6-kafka-check.ps1

. "$PSScriptRoot\common.ps1"
trap { Stop-Script $_ }
$null = Confirm-Account

$kafka = Get-KafkaInstance
if (-not $kafka) { throw "No Kafka server. Run 5-kafka.ps1 first." }
if ($kafka.State.Name -ne 'running') { throw "The Kafka server is $($kafka.State.Name). Start it with kafka-start.ps1." }

Write-Step "Waiting until Systems Manager can reach the server (up to 5 minutes)..."
for ($i = 0; $i -lt 30; $i++) {
    $info = Invoke-Aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$($kafka.InstanceId)"
    if ($info.InstanceInformationList | Where-Object { $_.PingStatus -eq 'Online' }) { break }
    Start-Sleep -Seconds 10
}
if (-not ($info.InstanceInformationList | Where-Object { $_.PingStatus -eq 'Online' })) {
    throw "Systems Manager can't reach the server yet. Wait 5 minutes and run this again."
}
Write-Ok "reachable"

# The check itself is in kafka-check.sh (it runs on the server).
$script = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot 'kafka-check.sh')).Replace("`r`n", "`n")
$commands = $script -split "`n"
$request = @{
    InstanceIds  = @($kafka.InstanceId)
    DocumentName = 'AWS-RunShellScript'
    Comment      = 'Milestone 19 Kafka check'
    Parameters   = @{ commands = $commands }
}
$tmp = [System.IO.Path]::GetTempFileName()
try {
    [System.IO.File]::WriteAllText($tmp, ($request | ConvertTo-Json -Depth 4 -Compress))
    $sent = Invoke-Aws ssm send-command --cli-input-json "file://$tmp"
} finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
$commandId = $sent.Command.CommandId

Write-Step "Running the check on the server (up to 4 minutes)..."
$result = $null
for ($i = 0; $i -lt 60; $i++) {
    Start-Sleep -Seconds 4
    $result = Find-Aws ssm get-command-invocation --command-id $commandId --instance-id $kafka.InstanceId
    if ($result -and $result.Status -notin 'Pending', 'InProgress', 'Delayed') { break }
}
if (-not $result -or $result.Status -in 'Pending', 'InProgress', 'Delayed') {
    throw "The check did not finish in 4 minutes. Run this script again."
}
$output = "$($result.StandardOutputContent)"
Write-Host ""
Write-Host $output

if ($output -match 'CHECK RESULT: PASS') {
    Write-Ok "Kafka works: the message written just now was read back."
} elseif ($output -match 'CHECK RESULT: NOT READY') {
    Write-Host "NOT READY YET: Kafka is still installing or starting. Wait 3 minutes and run this again." -ForegroundColor Yellow
    Write-Host "If it still says this after 10 minutes, copy this window's text to Claude (it holds no passwords)."
    exit 1
} elseif ($output -match 'CHECK RESULT: FAIL') {
    Write-Host "FAILED: Kafka answered, but the test message did not come back. Copy this window's text to Claude (it holds no passwords)." -ForegroundColor Red
    exit 1
} else {
    # The script itself broke: show its error output too.
    Write-Host "$($result.StandardErrorContent)" -ForegroundColor Yellow
    Write-Host "FAILED: the check could not run (status: $($result.Status)). Copy this window's text to Claude (it holds no passwords)." -ForegroundColor Red
    exit 1
}
