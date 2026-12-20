param(
    [string] $Program = 'node.exe',
    [switch] $ApplyFirewall,
    [switch] $EnableRemote
)

$ErrorActionPreference = 'Stop'
$nodePath = if ([IO.Path]::IsPathRooted($Program)) { (Get-Item -LiteralPath $Program).FullName }
    else { (Get-Command -Name $Program -CommandType Application).Source }
$sha = [System.Security.Cryptography.SHA256]::Create()
try {
    $pathBytes = [Text.Encoding]::UTF8.GetBytes($nodePath.ToLowerInvariant())
    $key = ([BitConverter]::ToString($sha.ComputeHash($pathBytes))).Replace('-', '').Substring(0, 16)
} finally { $sha.Dispose() }

$state = Join-Path $env:LOCALAPPDATA 'MIMIRemote'
$stamp = Join-Path $state "lan-firewall-48527-$key.ok"

if ($ApplyFirewall) {
    try {
        foreach ($protocol in 'TCP', 'UDP') {
            $name = "MIMI.LAN.$protocol.$key"
            $rule = Get-NetFirewallRule -Name $name -ErrorAction SilentlyContinue
            if ($rule) { Enable-NetFirewallRule -InputObject $rule | Out-Null }
            else {
                New-NetFirewallRule -Name $name -DisplayName "MIMI LAN $protocol" -Program $nodePath `
                    -Direction Inbound -Action Allow -Profile Any -Protocol $protocol `
                    -LocalPort 48527 -RemoteAddress LocalSubnet | Out-Null
            }
        }
        exit 0
    } catch { exit 1 }
}

if (-not (Test-Path -LiteralPath $stamp -PathType Leaf)) {
    $windowsPowershell = Join-Path $PSHOME 'powershell.exe'
    try {
        $arguments = '-NoProfile -ExecutionPolicy Bypass -File "{0}" -Program "{1}" -ApplyFirewall' -f $PSCommandPath, $nodePath
        $setup = Start-Process -FilePath $windowsPowershell -ArgumentList $arguments -Verb RunAs -WindowStyle Hidden -Wait -PassThru
        if ($setup.ExitCode -ne 0) { throw 'Firewall setup failed' }
        [IO.Directory]::CreateDirectory($state) | Out-Null
        [IO.File]::WriteAllText($stamp, '')
    } catch {
        [Console]::WriteLine('MIMI: Windows LAN access was not granted. Starting the library.')
    }
}

if ($EnableRemote) {
    $tailscale = Join-Path $env:ProgramFiles 'Tailscale\tailscale.exe'
    if (-not (Test-Path -LiteralPath $tailscale -PathType Leaf)) { $tailscale = (Get-Command tailscale.exe).Source }
    & $tailscale serve --bg --https=8443 http://127.0.0.1:48526
    exit $LASTEXITCODE
}
