# Запускает Xray с правами администратора и следит за ним.
# Ядро останавливается, когда приложение просит об этом или само закрывается.
param(
    [Parameter(Mandatory)] [string] $ConfigPath,
    [Parameter(Mandatory)] [string] $StateDir,
    [Parameter(Mandatory)] [int] $ParentPid
)
$ErrorActionPreference = 'Stop'
$stopFile = Join-Path $StateDir 'tun.stop'
$statusFile = Join-Path $StateDir 'tun.status'
$log = Join-Path $StateDir 'xray.log'
Remove-Item $stopFile -ErrorAction SilentlyContinue
$env:XRAY_LOCATION_ASSET = $PSScriptRoot
try {
    $core = Start-Process -FilePath (Join-Path $PSScriptRoot 'xray.exe') `
        -ArgumentList @('run', '-c', "`"$ConfigPath`"") -NoNewWindow -PassThru `
        -RedirectStandardOutput $log -RedirectStandardError "$log.err"
    Start-Sleep -Seconds 2
    if ($core.HasExited) { Set-Content $statusFile 'failed'; exit 1 }
    Set-Content $statusFile 'running'
    while (-not $core.HasExited) {
        $parentAlive = $null -ne (Get-Process -Id $ParentPid -ErrorAction SilentlyContinue)
        if ((Test-Path $stopFile) -or -not $parentAlive) {
            Stop-Process -Id $core.Id -Force
            break
        }
        Start-Sleep -Milliseconds 500
    }
    Set-Content $statusFile 'stopped'
} catch {
    Set-Content $statusFile 'failed'
    exit 1
} finally {
    Remove-Item $stopFile -ErrorAction SilentlyContinue
}
