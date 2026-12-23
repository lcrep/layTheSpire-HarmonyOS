param([string]$Ndk='D:\OpenHarmony\command-line-tools\sdk\default\openharmony\native')
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot/.."
try {
    [IO.Directory]::CreateDirectory("$PWD/work") | Out-Null
    $bin="$Ndk/llvm/bin"
    & "$bin/clang.exe" --target=x86_64-pc-windows-msvc -O2 -ffreestanding -fno-stack-protector -c tests/touch.c -o work/touch.obj
    if ($LASTEXITCODE) { throw "Touch test compilation failed" }
    & "$bin/lld-link.exe" /nodefaultlib /entry:main /subsystem:console work/touch.obj /out:work/touch.exe
    if ($LASTEXITCODE) { throw "Touch test linking failed" }
    & ./work/touch.exe
    if ($LASTEXITCODE) { throw "Touch test failed at line $LASTEXITCODE" }
    "PASS: coordinates, edge ordering, multitouch ownership, drag coalescing, release, cancellation, ring wrap and overflow"
    $java='D:\OpenHarmony\DevEco Studio\jbr\bin\java.exe'
    if (Test-Path 'work/classes/com/megacrit/cardcrawl/ui/panels/RenamePopup.class') {
        & $java -cp '../demo/java/lib/*' tests/PopupTest.java
        if ($LASTEXITCODE) { throw "Name popup hit tests failed" }
    } else {
        Write-Warning 'Run prepare.ps1 before the name popup tests.'
    }
} finally { Pop-Location }
