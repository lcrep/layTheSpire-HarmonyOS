# Check the packaged ABIs and the recorded menu round trip without injecting input.
param([string]$Log)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $hap=Get-Item 'entry/build/default/outputs/default/entry-default-unsigned.hap'
    $report=@("HAP SHA256 $((Get-FileHash $hap.FullName).Hash)", "HAP bytes $($hap.Length)")
    $z=[IO.Compression.ZipFile]::OpenRead($hap.FullName)
    try {
        $reader=[IO.StreamReader]::new($z.GetEntry('module.json').Open())
        try { $app=($reader.ReadToEnd() | ConvertFrom-Json).app } finally { $reader.Dispose() }
        if ($app.bundleName -ne 'org.local.slaythespire' -or $app.icon -ne '$media:app_icon') {throw 'Incorrect application identity'}
        $icon=$z.GetEntry('resources/base/media/app_icon.png').Open()
        try {
            if ((Get-FileHash -InputStream $icon -Algorithm SHA256).Hash -ne (Get-FileHash AppScope/resources/base/media/app_icon.png).Hash) {throw 'Launcher icon differs'}
        } finally { $icon.Dispose() }
        $report+="Bundle $($app.bundleName), packaged icon matches app_icon.png"
        if ($z.Entries.FullName -match '\.jar$') {throw 'unexpected jar in HAP'}
        foreach ($abi in 'x86_64','arm64-v8a') {
            $lib=$z.GetEntry("libs/$abi/libslaythespire.so")
            if (!$lib) {throw "missing $abi native library"}
            $s=[IO.BinaryReader]::new($lib.Open())
            try {
                $magic=$s.ReadUInt32()
                $s.ReadBytes(14)|Out-Null
                $machine=$s.ReadUInt16()
            } finally { $s.Dispose() }
            $expected=if($abi -eq 'x86_64'){62}else{183}
            if ($magic -ne 0x464c457f -or $machine -ne $expected) {throw "wrong ELF $abi"}
            $report+="$($lib.FullName) $($lib.Length) bytes, ELF machine $machine"
        }
    } finally { $z.Dispose() }
    $all=Get-Content work/gen/all.txt
    foreach ($cls in 'core/CardCrawlGame','screens/mainMenu/MainMenuScreen') {
        if ($all -cnotcontains "classes/com/megacrit/cardcrawl/$cls.c") {throw "Missing $cls"}
    }
    if (!(Select-String -Path work/aot.log -Pattern '^transpile OK' -Quiet)) {throw 'AOT failed'}
    $report+="TeaVM C inputs $($all.Count), com/megacrit entries $(($all -match '^classes/com/megacrit/').Count)"
    $pack=Get-Item work/desktop.bin
    $hash=(Get-FileHash $pack.FullName).Hash
    if ($hash -ne 'A9E35C25678CF3BB7B0F139668F51A61840E4151A195C6851F14F69CB4638CC7') {throw 'Unexpected resource pack'}
    $report+="Resource pack $($pack.Length) bytes SHA256 $hash"
    foreach ($src in 'com/stsvita/VitaLauncher','com/megacrit/cardcrawl/core/DisplayConfig') {
        $code=Get-Content "work/gen/classes/$src.c" -Raw
        if (!$code.Contains('sts_width()') -or !$code.Contains('sts_height()')) {throw "Missing native dimensions in $src"}
    }
    $policy=Get-Content "work/gen/classes/com/stsvita/backend/HarmonyTouch.c" -Raw
    foreach ($flag in 'Settings_isTouchScreen','Settings_TOUCHSCREEN_ENABLED','GameCursor_hidden') {
        if (!$policy.Contains("$flag = INT32_C(1)")) { throw "AOT missing $flag" }
    }
    $report+='AOT display and touch policy checks passed.'
    if (!$Log) {
        $report+='Package checks only. Runtime not verified.'
        $report | Set-Content results/build.txt -Encoding utf8
        $report
        return
    }
    $lines=Get-Content $Log -Raw
    $screen=[regex]::Match($lines,'Surface (\d+) x (\d+)')
    if (!$screen.Success) {throw 'Missing surface dimensions'}
    $w=$screen.Groups[1].Value
    $h=$screen.Groups[2].Value
    foreach ($test in "EGL size $w x $h","CardCrawlGame.create OK touch=true cursor=hidden ${w}x$h",'OHAudio start rc=0','nonzero music=[1-9]\d* sfx=[1-9]\d*',
             'frame=600 glError=0','(?s)MainMenuScreen=MAIN_MENU.*MainMenuScreen=PANEL_MENU.*MainMenuScreen=CHAR_SELECT.*MainMenuScreen=MAIN_MENU') {
        if ($lines -notmatch $test) {throw "Missing evidence for $test"}
    }
    if ($lines -match 'Game error|glError=[1-9a-f]|ERROR AsyncSaver|Exception|OPEN-FAILED|newSound FAILED') {
        throw "Unexpected errors in $Log"
    }
    $report+='Recorded main menu round trip, GL samples and audio output checks passed.'
    $report | Set-Content results/build.txt -Encoding utf8
    $report
} finally {Pop-Location}
