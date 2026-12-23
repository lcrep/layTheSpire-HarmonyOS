param(
    [string]$Target='127.0.0.1:5555',
    [string]$Hdc='D:\OpenHarmony\command-line-tools\sdk\default\openharmony\toolchains\hdc.exe',
    [string]$Hap="$PSScriptRoot/entry/build/default/outputs/default/entry-default-unsigned.hap",
    [switch]$SendAssets
)
$ErrorActionPreference='Stop'
$bundle='org.local.slaythespire'
$files='data/storage/el2/base/haps/entry/files'
$pack=Join-Path $PSScriptRoot 'work/desktop.bin'
function Invoke-MenuDevice {
    $lines=& $Hdc -t $Target @args 2>&1
    if ($LASTEXITCODE) {throw ($lines -join [Environment]::NewLine)}
    ($lines -join [Environment]::NewLine).Trim()
}
if (!(Test-Path -LiteralPath $Hap)) {throw 'Missing debug HAP. Run build.ps1 first.'}
if (!(Test-Path -LiteralPath $pack)) { & "$PSScriptRoot/assets.ps1" }
if ((Get-FileHash -LiteralPath $pack).Hash -ne 'A9E35C25678CF3BB7B0F139668F51A61840E4151A195C6851F14F69CB4638CC7') {
    throw 'Wrong or incomplete desktop.bin. Re-run assets.ps1 with the local v2.3.4 jar.'
}
$result=Invoke-MenuDevice install -r (Get-Item -LiteralPath $Hap).FullName
if ($result -notmatch 'install bundle successfully') {throw $result}
Write-Output $result
$marker="$files/assets/.complete-66a83e62-v1"
$installed=Invoke-MenuDevice shell -b $bundle ls $marker
if ($SendAssets -or $installed -ne $marker) {
    Invoke-MenuDevice shell -b $bundle mkdir -p $files
    $result=Invoke-MenuDevice file send -b $bundle $pack "/$files/desktop.bin"
    if ($result -notmatch 'FileTransfer finish.*393808411') {throw $result}
    Write-Output $result
}
$result=Invoke-MenuDevice shell aa start -a EntryAbility -b $bundle
if ($result -notmatch 'start ability successfully') {throw $result}
Write-Output $result
$limit=[DateTime]::UtcNow.AddSeconds(100)
do {
    Start-Sleep -Seconds 2
    $gamePid=Invoke-MenuDevice shell pidof $bundle
    if ($gamePid -notmatch '^\d+$') {throw 'The menu process exited. Check hilog -x -T StsHarmony.'}
    $log=Invoke-MenuDevice shell hilog -x -T StsHarmony -P $gamePid
    if ($log -match 'Game error|Cannot install assets|EGL bind failed|ERROR AsyncSaver|glError=[1-9a-fA-F]') {
        throw (($log -split '\r?\n' | Select-Object -Last 16) -join [Environment]::NewLine)
    }
    if ($log -match 'CardCrawlGame.create OK' -and $log -match 'MainMenuScreen=(MAIN_MENU|SAVE_SLOT)') {
        $log -split '\r?\n' | Where-Object {$_ -match 'MainMenuScreen=|CardCrawlGame.create OK|OHAudio|Extracted |EGL size'}
        return
    }
} while ([DateTime]::UtcNow -lt $limit)
throw 'Timed out waiting for the original main menu or the first-run save slot dialog.'
