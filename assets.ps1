param([switch]$Embed)
$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $jar=(Get-Item '../Slay.the.Spire1-v2.3.4/desktop-1.0.jar').FullName
    $hash=(Get-FileHash -LiteralPath $jar -Algorithm SHA256).Hash
    if ($hash -ne '66A83E62DB7019910D52B7DA44F8DA9DDA72F3CC3B58E8C8B02E77E057F47174') {throw 'Expected local v2.3.4 desktop jar'}
    $raw=(Get-Item 'entry/src/main/resources/rawfile').FullName
    Copy-Item '../.tools/freetype/docs/FTL.TXT' -Destination "$raw/FreeType.txt" -Force
    Copy-Item '../.tools/stb/LICENSE' -Destination "$raw/stb.txt" -Force
    $dirs='achievements','audio','beyondScene','bottomScene','cards','cardui','changelog','cityScene','endingScene','font','images','localization','oldCards','orbs','powers','shaders','title','vfx'
    $loose='default.fnt','default.png','particle.png','pre_particle.png','splash.jpg','uiskin.atlas','uiskin.json','uiskin.png','sfd.ser','build.properties'
    [IO.Directory]::CreateDirectory((Join-Path $PWD 'work'))|Out-Null
    [IO.Directory]::CreateDirectory((Join-Path $PWD 'AppScope/resources/base/media'))|Out-Null
    $z=[IO.Compression.ZipFile]::OpenRead($jar)
    try {
    if (!(Test-Path AppScope/resources/base/media/app_icon.png)) {throw "Missing app icon"}
        $file=if ($Embed) { "$raw/desktop.bin" } else { Join-Path $PWD 'work/desktop.bin' }
        $out=[IO.BinaryWriter]::new([IO.File]::Create($file))
        $count=0
        try {
            $out.Write([uint32]0x02340001)
            foreach($e in $z.Entries){
                $n=$e.FullName
                if(!$e.Name -or ($n.Split('/')[0] -cnotin $dirs -and $n -cnotin $loose)){continue}
                if($n.Contains('..') -or $n.Contains('\') -or $n.EndsWith('.class')) {throw "Unexpected resource: $n"}
                $key=[Text.Encoding]::UTF8.GetBytes($n)
                $out.Write([uint32]$key.Length)
                $out.Write([uint32]$e.Length)
                $out.Write($key)
                $stream=$e.Open()
                try { $stream.CopyTo($out.BaseStream) } finally { $stream.Dispose() }
                $count++
            }
            $out.Write([uint32]0)
            "$count files, $($out.BaseStream.Length) bytes"
        } finally { $out.Dispose() }
    } finally { $z.Dispose() }
} finally {Pop-Location}
