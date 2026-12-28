# Testing the AWS scripts without AWS

`fake-aws.py` pretends to be the `aws` command (Linux or macOS, with PowerShell 7 installed).
It remembers what was "created" in `/tmp/fakeaws/state.json`, writes every call's exact
arguments to `/tmp/fakeaws/log`, and REJECTS arguments that Windows PowerShell often breaks:
a filter or tag split at its comma, or "System.Object[]" instead of a value.

    mkdir -p /tmp/fakeaws && cp scripts/aws/test/fake-aws.py /tmp/fakeaws/aws && chmod +x /tmp/fakeaws/aws
    export PATH=/tmp/fakeaws:$PATH AWS_PROFILE=shop
    echo yes | pwsh -File scripts/aws/1-network.ps1

You don't need this on Windows; it's how the scripts were checked before you ran them.
