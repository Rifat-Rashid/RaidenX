param(
    [Parameter(Mandatory)] [string] $FfdecJar,
    [string] $Swf = (Join-Path $PSScriptRoot '../r.swf'),
    [string] $Output = (Join-Path $PSScriptRoot '../reverse_engineering')
)

$ErrorActionPreference = 'Stop'
$FfdecJar = (Resolve-Path -LiteralPath $FfdecJar).Path
$Swf = (Resolve-Path -LiteralPath $Swf).Path
$Output = (New-Item -ItemType Directory -Path $Output -Force).FullName

function Invoke-Ffdec {
    & java -jar $FfdecJar @args
    if ($LASTEXITCODE -ne 0) {
        throw "FFDec exited with code $LASTEXITCODE"
    }
}

Invoke-Ffdec -help -all | Set-Content -LiteralPath (Join-Path $Output 'ffdec-help.txt') -Encoding utf8
Invoke-Ffdec -header $Swf | Set-Content -LiteralPath (Join-Path $Output 'header.txt') -Encoding utf8
Invoke-Ffdec -dumpSWF $Swf | Set-Content -LiteralPath (Join-Path $Output 'tags.txt') -Encoding utf8
Invoke-Ffdec -export script (Join-Path $Output 'actionscript') $Swf
Invoke-Ffdec -format script:pcodehex -export script (Join-Path $Output 'pcode') $Swf
Invoke-Ffdec -swf2xml $Swf (Join-Path $Output 'structure.xml')
Invoke-Ffdec -format 'shape:svg,morphshape:svg' -export 'shape,morphshape' (Join-Path $Output 'vector') $Swf
Invoke-Ffdec -export 'image,sound,font,text,binaryData' (Join-Path $Output 'resources') $Swf
