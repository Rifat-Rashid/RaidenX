# Encode the supplied square cover at Android launcher densities, without redrawing it.
param(
    [string]$Source = "$PSScriptRoot/../reverse_engineering/staging/launcher/raidenx-cover.png",
    [string]$FFmpeg = "ffmpeg"
)
$ErrorActionPreference = "Stop"
$art = (Resolve-Path -LiteralPath $Source).Path
$res = (Resolve-Path -LiteralPath "$PSScriptRoot/../app/src/main/res").Path
$outputs = @{
    "drawable-nodpi/raidenx_cover.webp" = 432
    "mipmap-mdpi/ic_launcher.webp" = 48
    "mipmap-hdpi/ic_launcher.webp" = 72
    "mipmap-xhdpi/ic_launcher.webp" = 96
    "mipmap-xxhdpi/ic_launcher.webp" = 144
    "mipmap-xxxhdpi/ic_launcher.webp" = 192
}
foreach ($output in $outputs.GetEnumerator()) {
    $edge = $output.Value
    $path = Join-Path $res $output.Key
    & $FFmpeg -hide_banner -loglevel error -y -i $art -frames:v 1 `
        -vf "scale=${edge}:${edge}:flags=lanczos" -c:v libwebp -quality 95 -compression_level 6 $path
    if ($LASTEXITCODE -ne 0) { throw "Could not encode $path" }
}
