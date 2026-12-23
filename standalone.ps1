param([string]$Studio='D:\OpenHarmony\DevEco Studio')
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $pack=Join-Path $PSScriptRoot 'work/desktop.bin'
    $raw=Join-Path $PSScriptRoot 'entry/src/main/resources/rawfile/desktop.bin'
    $output=Join-Path $PSScriptRoot 'entry/build/default/outputs/default/entry-default-unsigned.hap'
    $dest=Join-Path $PSScriptRoot 'dist/SlayTheSpire-HarmonyOS-unsigned.hap'
    $expected='A9E35C25678CF3BB7B0F139668F51A61840E4151A195C6851F14F69CB4638CC7'
    if (!(Test-Path -LiteralPath $pack)) { & ./assets.ps1 }
    if ((Get-FileHash -LiteralPath $pack).Hash -ne $expected) { throw 'Wrong resource pack' }
    $staged=!(Test-Path -LiteralPath $raw)
    if ($staged) { Move-Item -LiteralPath $pack -Destination $raw }
    try {
        & ./build.ps1 -PackageOnly -Studio $Studio
        $zip=[IO.Compression.ZipFile]::OpenRead($output)
        try {
            foreach ($path in 'module.json','ets/modules.abc','libs/arm64-v8a/libslaythespire.so','libs/x86_64/libslaythespire.so','resources/rawfile/desktop.bin') {
                if (!$zip.GetEntry($path).Length) { throw "Missing $path" }
            }
            $icon=$zip.GetEntry('resources/base/media/app_icon.png').Open()
            try {
                if ((Get-FileHash -InputStream $icon -Algorithm SHA256).Hash -ne (Get-FileHash AppScope/resources/base/media/app_icon.png).Hash) {throw 'Embedded icon differs'}
            } finally { $icon.Dispose() }
            $data=$zip.GetEntry('resources/rawfile/desktop.bin').Open()
            try {
                if ((Get-FileHash -InputStream $data -Algorithm SHA256).Hash -ne $expected) {
                    throw 'Embedded resource pack differs from the verified resource pack'
                }
            } finally { $data.Dispose() }
        } finally { $zip.Dispose() }
        [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest))|Out-Null
        Copy-Item -LiteralPath $output -Destination $dest -Force
    } finally {
        if ($staged) { Move-Item -LiteralPath $raw -Destination $pack }
    }
    # Keep the usual compact package available for the space-constrained emulator.
    if ($staged) { & ./build.ps1 -PackageOnly -Studio $Studio }
    Get-Item -LiteralPath $dest | Select-Object FullName,Length
    (Get-FileHash -LiteralPath $dest).Hash
} finally { Pop-Location }
