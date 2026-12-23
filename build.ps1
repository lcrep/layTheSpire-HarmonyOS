param(
    [string]$Studio='D:\OpenHarmony\DevEco Studio',
    [string]$Ndk='D:\OpenHarmony\command-line-tools\sdk\default\openharmony\native',
    [switch]$PackageOnly
)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
$oldJava=$env:JAVA_HOME
$oldSdk=$env:DEVECO_SDK_HOME
$oldPath=$env:Path
try {
    $env:JAVA_HOME="$Studio\jbr"
    $env:DEVECO_SDK_HOME="$Studio\sdk"
    $env:Path="$env:JAVA_HOME\bin;$env:Path"
    $header = 'artwork/header.jpg'
    if (Test-Path -LiteralPath $header) {
        & "$env:JAVA_HOME/bin/java.exe" "-Djava.awt.headless=true" java/LauncherIcon.java $header AppScope/resources/base/media/app_icon.png
        if ($LASTEXITCODE) {throw 'Header icon crop failed'}
    }
    if (!$PackageOnly) {
        & ./prepare.ps1 -Jdk $env:JAVA_HOME
        & ./assets.ps1
        foreach ($arch in 'x86_64','arm64-v8a') {
            & ./native.ps1 -Arch $arch -Ndk $Ndk
        }
    }
    hvigorw assembleHap --mode module -p product=default -p module=entry@default -p buildMode=debug --daemon
    if ($LASTEXITCODE) {throw 'Hvigor build failed'}
} finally {
    $env:JAVA_HOME=$oldJava
    $env:DEVECO_SDK_HOME=$oldSdk
    $env:Path=$oldPath
    Pop-Location
}
