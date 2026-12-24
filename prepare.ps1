param([string]$Jdk='D:\OpenHarmony\DevEco Studio\jbr')
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
$jar=(Get-Item '../Slay.the.Spire1-v2.3.4/desktop-1.0.jar').FullName
if ((Get-FileHash -LiteralPath $jar).Hash -ne '66A83E62DB7019910D52B7DA44F8DA9DDA72F3CC3B58E8C8B02E77E057F47174') {throw 'Expected local v2.3.4 desktop jar'}
$deps='../demo/java/lib/*'
$utf8=[Text.UTF8Encoding]::new($false)
function Write-Source([string]$path,[string]$src) {
    [IO.File]::WriteAllText((Join-Path $PWD $path), $src, $utf8)
}
foreach($dir in 'work/src/com/stsvita/gen','work/classes','work/gen','work/glue','results'){
    [IO.Directory]::CreateDirectory((Join-Path $PWD $dir))|Out-Null
}
foreach($part in 'backend','backend/stubs','transpiler') {
    Copy-Item -Path "../stspsvita/$part/src/main/java/*" -Destination work/src -Force -Recurse
}
Copy-Item -Path '../stspsvita/transpiler/src/main/resources/*' -Destination work/classes -Recurse -Force
$base='work/src/com/stsvita'
Write-Source "$base/gen/BuildFlags.java" 'package com.stsvita.gen; public final class BuildFlags { public static final boolean BENCH=false; }'
# Retain compatibility bridges, omit Vita gameplay and particle optimizations.
$shims="$base/build/ClasslibShims.java"
$s=Get-Content $shims -Raw -Encoding UTF8
$start=$s.IndexOf('                if (substepped(cls, context))')
$end=$s.IndexOf('        if (cls.getName().startsWith("com.codedisaster.steamworks.")')
if ($start -lt 0 -or $end -lt $start) {throw 'ClasslibShims layout changed'}
Write-Source $shims ($s.Substring(0,$start)+"        }"+[Environment]::NewLine+$s.Substring($end))
foreach($file in 'VitaLauncher','backend/VitaFiles','backend/VitaAudio','backend/VitaInput','backend/VitaFileHandle','../megacrit/cardcrawl/helpers/AsyncSaver','backend/VitaNatives','../megacrit/cardcrawl/core/DisplayConfig','backend/VitaApplication','backend/VitaGraphics','build/BuildVita') {
    $p="$base/$file.java"
    $s=(Get-Content $p -Raw -Encoding UTF8).Replace('112 * 1024 * 1024','256 * 1024 * 1024')
    if ($file -eq '../megacrit/cardcrawl/helpers/AsyncSaver') {
        $s=$s.Replace('if (BuildFlags.BENCH && filepath.indexOf('':'') < 0) {','if (!new java.io.File(filepath).isAbsolute()) {').Replace('filepath = "bench/" + filepath;', 'filepath = com.stsvita.backend.VitaFiles.DATA + filepath;')
    }
    if ($file -eq 'backend/VitaAudio') {
        # Explicit pause is not a natural track completion.
        $pause='if (handle != 0) nMusicPause(handle);'
        if (!$s.Contains($pause)) { throw 'Unexpected audio backend' }
        $s=$s.Replace($pause, $pause + [Environment]::NewLine + '            wasPlaying = false;')
    }
    if ($file -eq 'backend/VitaInput') {
        $s=$s.Replace('if (touched) {','if (touched || wasTouched) {').Replace('processor.touchUp(lastX, lastY,','processor.touchUp(x, y,')
        $s=$s.Replace('com.badlogic.gdx.controllers.Controllers.stsvRegister(controller);','// The phone exposes touch only.').Replace('dispatchControllerEvents(btns, pressed, released);','') -replace '(?m)^\s*VitaNatives.log\("\[ime\] entered .*$', ''
    }
    if ($file -eq 'backend/VitaFileHandle') {
        $s=$s.Replace('IMAGE_CACHE_BUDGET = 20 *','IMAGE_CACHE_BUDGET = 8 *')
        $s=$s.Replace('private static int imageCacheBytes;', 'private static int imageCacheBytes;
    static void trimImages() {
        int bytes = imageCacheBytes;
        imageCache.clear();
        imageCacheBytes = 0;
        VitaNatives.log("[memory] cleared image cache bytes=" + bytes);
    }')
        # The desktop asset manifest has no Vita DDS replacements.
        $start=$s.IndexOf('        // JPGs use <name>.jpg.dds')
        $end=$s.IndexOf('        if (isMissingCjkFont(p))', $start)
        if ($start -lt 0 -or $end -lt $start) { throw 'Unexpected image loader' }
        $s=$s.Substring(0,$start)+$s.Substring($end)
        $s=$s.Replace('super(redirect(resolvedPath), type);','super(resolvedPath, type);')
    }
    if ($file -eq 'backend/VitaFiles') {
        $s=$s.Replace('"ux0:data/stsvita/";','sandbox();
    private static String sandbox() {
        StringBuilder path=new StringBuilder();
        for(int i=0;;i++) {
            int ch=VitaNatives.pathByte(i);
            if(ch==0) return path.append("/").toString();
            path.append((char)ch);
        }
    }')
    }
    if ($file -eq 'backend/VitaNatives') {
        $s=$s.Replace('private VitaNatives()', '@Import(name="sts_cancelled") public static native int cancelled();
    @Import(name="sts_trim_requested") public static native int trimRequested();
    @Import(name="sts_width") public static native int screenWidth();
    @Import(name="sts_height") public static native int screenHeight();
    @Import(name="menu_path_byte") public static native int pathByte(int i);
    private VitaNatives()')
    }
    if ($file -eq '../megacrit/cardcrawl/core/DisplayConfig') {
        $s=Get-Content java/DisplayConfig.java -Raw -Encoding UTF8
    }
    $s=$s.Replace('"Vita";','"Harmony";')
    if ($file -eq 'backend/VitaApplication') {
        $s=$s.Replace('public int width = 960;', 'public int width = VitaNatives.screenWidth();').Replace('public int height = 544;', 'public int height = VitaNatives.screenHeight();')
        $s=$s.Replace('graphics.beginFrame();','if (VitaNatives.trimRequested()!=0) VitaFileHandle.trimImages();
            graphics.beginFrame();')
        $s=$s.Replace('input.update();','input.update();
            HarmonyTouch.syncCursor();')
        $s=$s.Replace('listener.create();','VitaNatives.log("CardCrawlGame.create begin");
        listener.create();
        HarmonyTouch.syncCursor();
        VitaNatives.log("CardCrawlGame.create OK touch="+com.megacrit.cardcrawl.core.Settings.isTouchScreen+" cursorHidden="+com.megacrit.cardcrawl.core.GameCursor.hidden+" "+graphics.getWidth()+"x"+graphics.getHeight());
        Object lastMode=null, lastScreen=null;').Replace('listener.render();','listener.render();
            HarmonyTouch.observeBattle();
            Object mode=com.megacrit.cardcrawl.core.CardCrawlGame.mode;
            var menu=com.megacrit.cardcrawl.core.CardCrawlGame.mainMenuScreen;
            Object screen=menu==null ? null : menu.screen;
            if (mode!=lastMode || screen!=lastScreen) {
                VitaNatives.log("mode="+mode+" MainMenuScreen="+screen);
                lastMode=mode; lastScreen=screen;
            }')
    }
    if ($file -eq 'VitaLauncher'){
        $s=$s.Replace('cfg.width = 960;', 'cfg.width = com.stsvita.backend.VitaNatives.screenWidth();').Replace('cfg.height = 544;', 'cfg.height = com.stsvita.backend.VitaNatives.screenHeight();')
        $s=$s.Replace('com.stsvita.gen.TypeManifest.install();','try { launch(); } catch (Throwable e) {
            com.stsvita.backend.VitaNatives.log("Game error "+e);
            e.printStackTrace();
        }
    }
    private static void launch() {
        com.stsvita.gen.TypeManifest.install();')
    }
    Write-Source $p $s
}
& "$Jdk/bin/javac.exe" --release 17 -proc:none -cp $deps -d work/classes java/Manifest.java java/PopupLayout.java java/MobileLayout.java
if ($LASTEXITCODE) { throw 'manifest compile failed' }
& "$Jdk/bin/java.exe" -cp "work/classes;$deps" Manifest $jar
if ($LASTEXITCODE) { throw 'manifest failed' }
Copy-Item java/HarmonyTouch.java,java/RoomRestart.java "$base/backend/" -Force
$sources=Get-ChildItem work/src -Recurse -Filter *.java | Select-Object -ExpandProperty FullName
& "$Jdk/bin/javac.exe" --release 17 -proc:none -encoding UTF-8 -cp "$jar;$deps" -d work/classes $sources
if ($LASTEXITCODE) { throw 'backend compile failed' }
& "$Jdk/bin/java.exe" -cp "work/classes;$deps" PopupLayout $jar work/classes
if ($LASTEXITCODE) { throw 'Name dialog layout adaptation failed' }
& "$Jdk/bin/java.exe" -cp "work/classes;$deps" MobileLayout $jar work/classes
if ($LASTEXITCODE) { throw 'Mobile layout adaptation failed' }
& "$Jdk/bin/java.exe" -Xmx5g -XX:ActiveProcessorCount=6 -XX:+UnlockExperimentalVMOptions -XX:hashCode=2 -cp "work/classes;$jar;$deps" com.stsvita.build.BuildVita $jar work/gen *> work/aot.log
if ($LASTEXITCODE) { throw 'TeaVM failed, see work/aot.log' }
} finally { Pop-Location }
