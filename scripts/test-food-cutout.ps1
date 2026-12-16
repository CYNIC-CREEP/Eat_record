param(
    [switch]$Evaluate,
    [string]$ReferenceDecoder
)

$ErrorActionPreference = 'Stop'
$TaskRoot = Split-Path -Parent $PSScriptRoot
$TaskOutput = Join-Path $TaskRoot 'build/food-cutout-tests'
New-Item -Path $TaskOutput -ItemType Directory -Force | Out-Null
$TaskVswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio/Installer/vswhere.exe'
$TaskInstallations = @(& $TaskVswhere -all -products '*' -property installationPath)
$TaskVcvars = $TaskInstallations | ForEach-Object { Join-Path $_ 'VC/Auxiliary/Build/vcvars64.bat' } |
    Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $TaskVcvars) { throw 'MSVC C++ Build Tools are required for the host mask-policy tests' }

Push-Location $TaskRoot
try {
    foreach ($TaskSource in @('tests/FocusedCutoutPolicyTest.cpp', 'tests/CutoutPromptPolicyTest.cpp',
                              'scripts/focused-cutout-policy.cpp', 'scripts/food-cutout-prompt.cpp')) {
        $TaskName = [IO.Path]::GetFileNameWithoutExtension($TaskSource)
        $TaskExecutable = Join-Path $TaskOutput ($TaskName + '.exe')
        $TaskObject = Join-Path $TaskOutput ($TaskName + '.obj')
        $TaskCommand = 'call "{0}" >nul && cl /nologo /std:c++17 /O2 /EHsc "{1}" /Fe:"{2}" /Fo:"{3}"' -f `
            $TaskVcvars, $TaskSource, $TaskExecutable, $TaskObject
        & cmd /d /s /c $TaskCommand
        if ($LASTEXITCODE -ne 0) { throw "C++ compilation failed for $TaskName" }
        if ($TaskSource.StartsWith('tests/')) {
            & $TaskExecutable
            if ($LASTEXITCODE -ne 0) { throw "Mask-policy checks failed for $TaskName" }
        }
    }
    if ($Evaluate) {
        $TaskCorpus = Get-Content -LiteralPath tests/food-cutout/cases.json -Encoding UTF8 -Raw | ConvertFrom-Json
        foreach ($TaskCase in $TaskCorpus.cases) {
            $TaskImage = Join-Path (Join-Path $TaskRoot 'tests/food-cutout') $TaskCase.file
            if (-not (Test-Path -LiteralPath $TaskImage)) { throw "Local corpus file is missing: $TaskImage" }
            if ((Get-FileHash -LiteralPath $TaskImage -Algorithm SHA256).Hash.ToLowerInvariant() -ne $TaskCase.sha256) {
                throw "Corpus digest differs for $($TaskCase.id)"
            }
        }
        $TaskModels = Get-Content -LiteralPath assets/models/model_manifest.json -Encoding UTF8 -Raw | ConvertFrom-Json
        $TaskArguments = @('scripts/evaluate-food-cutout.py', '--output', (Join-Path $TaskOutput 'corpus'),
            '--prompt-decoder', (Join-Path $TaskRoot ('build/deps/vision/' + $TaskModels.refiner.decoder.file)),
            '--policy-runner', (Join-Path $TaskOutput 'food-cutout-prompt.exe'))
        if ($ReferenceDecoder) { $TaskArguments += @('--reference-decoder', $ReferenceDecoder) }
        & python @TaskArguments
        if ($LASTEXITCODE -ne 0) { throw 'Desktop food-corpus evaluation failed' }
    }
} finally {
    Pop-Location
}
