<#
.SYNOPSIS
    Compiles src/main/c/native_math.c into a 64-bit Windows shared library
    at native/build/native_math.dll for Java 25 FFM Linker integration.
#>
[CmdletBinding()]
param(
    [string]$CompilerPath
)

$ErrorActionPreference = 'Stop'

$nativeDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = Split-Path -Parent $nativeDir
$sourceFile = Join-Path $repoRoot 'src\main\c\native_math.c'
$includeDir = Join-Path $repoRoot 'src\main\c'
$buildDir = Join-Path $nativeDir 'build'
$outputDll = Join-Path $buildDir 'native_math.dll'

if (-not (Test-Path $sourceFile)) {
    throw "Missing C source file: $sourceFile"
}
if (-not (Test-Path $buildDir)) {
    New-Item -ItemType Directory -Path $buildDir -Force | Out-Null
}

function Test-Is64BitGcc {
    param([string]$Exe)
    if (-not $Exe -or -not (Test-Path $Exe)) { return $false }
    try {
        $machine = (& $Exe -dumpmachine 2>$null | Out-String).Trim()
        return $machine -match '^(x86_64|amd64)'
    } catch {
        return $false
    }
}

function Find-64BitCompiler {
    param([string]$Requested)

    if ($Requested) {
        if (-not (Test-Path $Requested)) {
            throw "Requested compiler not found: $Requested"
        }
        $name = Split-Path -Leaf $Requested
        if ($name -like 'gcc*' -and -not (Test-Is64BitGcc $Requested)) {
            throw "Compiler '$Requested' does not target 64-bit x86_64/amd64."
        }
        $kind = 'gcc'
        if ($name -like 'clang*') {
            $kind = 'clang'
        } elseif ($name -eq 'cl.exe') {
            $kind = 'msvc'
        }
        return @{ Kind = $kind; Path = $Requested }
    }

    foreach ($cmdName in @('x86_64-w64-mingw32-gcc', 'gcc')) {
        $cmd = Get-Command $cmdName -ErrorAction SilentlyContinue
        if ($cmd -and (Test-Is64BitGcc $cmd.Source)) {
            return @{ Kind = 'gcc'; Path = $cmd.Source }
        }
    }

    $candidateGccs = @(
        'C:\Users\mhyas\VolumeD\Softwares\winlibs-x86_64\mingw64\bin\gcc.exe',
        'C:\msys64\ucrt64\bin\gcc.exe',
        'C:\msys64\mingw64\bin\gcc.exe'
    )
    $winGetRoot = Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages'
    if (Test-Path $winGetRoot) {
        $winLibsBins = Get-ChildItem -Path $winGetRoot -Directory -Filter '*WinLibs*' -ErrorAction SilentlyContinue |
            ForEach-Object { Join-Path $_.FullName 'mingw64\bin\gcc.exe' }
        $candidateGccs += $winLibsBins
    }
    $softwaresRoot = Join-Path $env:USERPROFILE 'VolumeD\Softwares'
    if (Test-Path $softwaresRoot) {
        $localGccs = Get-ChildItem -Path $softwaresRoot -Filter 'gcc.exe' -Recurse -Depth 4 -ErrorAction SilentlyContinue |
            Select-Object -ExpandProperty FullName
        $candidateGccs += $localGccs
    }

    foreach ($candidate in $candidateGccs) {
        if (Test-Is64BitGcc $candidate) {
            return @{ Kind = 'gcc'; Path = $candidate }
        }
    }

    $clangCmd = Get-Command 'clang' -ErrorAction SilentlyContinue
    if ($clangCmd) {
        return @{ Kind = 'clang'; Path = $clangCmd.Source }
    }
    if (Test-Path 'C:\Program Files\LLVM\bin\clang.exe') {
        return @{ Kind = 'clang'; Path = 'C:\Program Files\LLVM\bin\clang.exe' }
    }

    $clCmd = Get-Command 'cl.exe' -ErrorAction SilentlyContinue
    if ($clCmd) {
        return @{ Kind = 'msvc'; Path = $clCmd.Source }
    }

    throw @"
No 64-bit Windows C compiler found (32-bit MinGW 'mingw32' cannot target 64-bit Java 25).
Install WinLibs 64-bit GCC (e.g. 'winget install BrechtSanders.WinLibs.POSIX.UCRT') or LLVM/MSVC and re-run.
"@
}

$compiler = Find-64BitCompiler -Requested $CompilerPath
Write-Host "Using $($compiler.Kind) compiler: $($compiler.Path)"

$compilerBin = Split-Path -Parent $compiler.Path
$originalPath = $env:Path
$env:Path = "$compilerBin;$env:Path"
try {
    switch ($compiler.Kind) {
        'gcc' {
            & $compiler.Path -std=c11 -O2 -Wall -Wextra -Werror -pedantic -shared `
                -I $includeDir $sourceFile -o $outputDll -lm
        }
        'clang' {
            & $compiler.Path --target=x86_64-w64-windows-gnu -std=c11 -O2 -Wall -Wextra -Werror -pedantic -shared `
                -I $includeDir $sourceFile -o $outputDll -lm
        }
        'msvc' {
            $objFile = Join-Path $buildDir 'native_math.obj'
            & $compiler.Path /nologo /O2 /W4 /WX /LD "/I$includeDir" "/Fo$objFile" "/Fe$outputDll" $sourceFile
        }
    }
    if ($LASTEXITCODE -ne 0) {
        throw "Native compilation failed with exit code $LASTEXITCODE"
    }

    $dllInfo = Get-Item $outputDll
    Write-Host "Built shared library: $($dllInfo.FullName) ($($dllInfo.Length) bytes)"

    $objdump = Join-Path $compilerBin 'objdump.exe'
    if (Test-Path $objdump) {
        $headerLines = & $objdump -f $outputDll | Select-String 'file format'
        if ($headerLines) {
            Write-Host ($headerLines -join "`n")
        }
    }
} finally {
    $env:Path = $originalPath
}
