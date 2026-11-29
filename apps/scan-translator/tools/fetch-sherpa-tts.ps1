$ErrorActionPreference = 'Stop'
$speechVersion = '2.0.3'
$speechSha256 = '4C766E2E74C9D33D595338C21FE3B305C73BA45D47E96A235675C33142A2EC50'
$speechProject = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$speechLibraries = Join-Path $speechProject 'app/libs'
$speechTarget = Join-Path $speechLibraries "sherpa-onnx-$speechVersion.aar"
$speechTemporary = "$speechTarget.download"
New-Item -ItemType Directory -Force -Path $speechLibraries | Out-Null
if ((Test-Path -LiteralPath $speechTarget) -and
    (Get-FileHash -LiteralPath $speechTarget -Algorithm SHA256).Hash -eq $speechSha256) {
    Write-Output "sherpa-onnx $speechVersion AAR already verified."
    exit 0
}
try {
    Invoke-WebRequest "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$speechVersion/sherpa-onnx-$speechVersion.aar" -OutFile $speechTemporary
    if ((Get-FileHash -LiteralPath $speechTemporary -Algorithm SHA256).Hash -ne $speechSha256) {
        throw 'Official speech AAR SHA-256 mismatch; the installed dependency was not replaced.'
    }
    Move-Item -LiteralPath $speechTemporary -Destination $speechTarget -Force
    Write-Output "Verified sherpa-onnx $speechVersion with armeabi-v7a and arm64-v8a support."
} finally {
    if (Test-Path -LiteralPath $speechTemporary) { Remove-Item -LiteralPath $speechTemporary }
}
