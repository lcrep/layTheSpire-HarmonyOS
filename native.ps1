param([string]$Ndk='D:\OpenHarmony\command-line-tools\sdk\default\openharmony\native',
      [ValidateSet('x86_64','arm64-v8a')][string]$Arch='x86_64')
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    $bin="$Ndk/build-tools/cmake/bin"
    $build="work/native-$Arch"
    & "$bin/cmake.exe" -G Ninja -S core -B $build "-DCMAKE_TOOLCHAIN_FILE=$Ndk/build/cmake/ohos.toolchain.cmake" "-DCMAKE_MAKE_PROGRAM=$bin/ninja.exe" "-DOHOS_ARCH=$Arch"
    if ($LASTEXITCODE) {throw 'CMake failed'}
    & "$bin/cmake.exe" --build $build --parallel 8 *> "work/native-$Arch.log"
    if ($LASTEXITCODE) {throw "NDK compile failed: work/native-$Arch.log"}
} finally {Pop-Location}
