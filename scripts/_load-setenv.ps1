function Resolve-IamsRepoRoot {
    return (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
}

function Resolve-IamsDotEnvPath {
    param([string]$EnvFile = "")

    if ($EnvFile) {
        if (Test-Path -LiteralPath $EnvFile) {
            return (Resolve-Path -LiteralPath $EnvFile).Path
        }
        return $null
    }

    $repoEnv = Join-Path (Resolve-IamsRepoRoot) ".env"
    if (Test-Path -LiteralPath $repoEnv) {
        return $repoEnv
    }
    return $null
}

function Get-IamsDotEnvValues {
    param([string]$EnvFile = "")

    $result = @{}
    $envPath = Resolve-IamsDotEnvPath -EnvFile $EnvFile
    if (-not $envPath) {
        return @{ Path = $null; Values = $result }
    }

    foreach ($line in Get-Content -LiteralPath $envPath) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith("#")) {
            continue
        }
        if ($trimmed -match '^(?i)export\s+(.+)$') {
            $trimmed = $matches[1].Trim()
        }
        if ($trimmed -match '^([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
            $key = $matches[1].ToUpperInvariant()
            $val = $matches[2]
            if (($val.StartsWith('"') -and $val.EndsWith('"') -and $val.Length -ge 2) -or
                ($val.StartsWith("'") -and $val.EndsWith("'") -and $val.Length -ge 2)) {
                $val = $val.Substring(1, $val.Length - 2)
            }
            $result[$key] = $val
        }
    }

    return @{ Path = $envPath; Values = $result }
}

function Resolve-IamsSetEnvPath {
    param([string]$TomcatHome = "")

    $candidates = @()
    if ($TomcatHome) { $candidates += $TomcatHome }
    if ($env:CATALINA_HOME) { $candidates += $env:CATALINA_HOME }
    $candidates += "C:\tomcat\apache-tomcat-10.1.62"

    foreach ($homeDir in $candidates) {
        $candidate = Join-Path $homeDir "bin\setenv.bat"
        if (Test-Path -LiteralPath $candidate) {
            return $candidate
        }
    }
    return $null
}

function Get-IamsSetEnvValues {
    param([string]$TomcatHome = "")

    $result = @{}
    $setenvPath = Resolve-IamsSetEnvPath -TomcatHome $TomcatHome
    if (-not $setenvPath) {
        return @{ Path = $null; Values = $result }
    }

    foreach ($line in Get-Content -LiteralPath $setenvPath) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith("::") -or $trimmed -match '^(?i)rem\s' -or $trimmed -match '^(?i)@?echo\s') {
            continue
        }

        if ($line -match '^\s*(?i)set\s+"(IAMS_[A-Z0-9_]+)=(.*)"\s*$') {
            $result[$matches[1].ToUpperInvariant()] = $matches[2]
        }
        elseif ($line -match '^\s*(?i)set\s+(IAMS_[A-Z0-9_]+)=(.*)$') {
            $result[$matches[1].ToUpperInvariant()] = $matches[2]
        }
    }

    return @{ Path = $setenvPath; Values = $result }
}

function Resolve-IamsConfigValue {
    param(
        [Parameter(Mandatory = $true)][string]$EnvVarName,
        [string]$EnvFile = "",
        [string]$TomcatHome = ""
    )

    foreach ($scope in @("Process", "User", "Machine")) {
        $existing = [Environment]::GetEnvironmentVariable($EnvVarName, $scope)
        if (-not [string]::IsNullOrEmpty($existing)) {
            return $existing
        }
    }

    $key = $EnvVarName.ToUpperInvariant()
    $dotEnv = Get-IamsDotEnvValues -EnvFile $EnvFile
    if ($dotEnv.Path -and $dotEnv.Values.ContainsKey($key)) {
        $val = $dotEnv.Values[$key]
        if (-not [string]::IsNullOrEmpty($val)) {
            Write-Host "Using $EnvVarName from '$($dotEnv.Path)'." -ForegroundColor DarkGray
            return $val
        }
    }

    $loaded = Get-IamsSetEnvValues -TomcatHome $TomcatHome
    if ($loaded.Path -and $loaded.Values.ContainsKey($key)) {
        $val = $loaded.Values[$key]
        if (-not [string]::IsNullOrEmpty($val)) {
            Write-Host "Using $EnvVarName from '$($loaded.Path)'." -ForegroundColor DarkGray
            return $val
        }
    }

    return $null
}

function Resolve-IamsSecretValue {
    param(
        [Parameter(Mandatory = $true)][string]$EnvVarName,
        [Parameter(Mandatory = $true)][string]$Prompt,
        [string]$EnvFile = "",
        [string]$TomcatHome = ""
    )

    $resolved = Resolve-IamsConfigValue -EnvVarName $EnvVarName -EnvFile $EnvFile -TomcatHome $TomcatHome
    if (-not [string]::IsNullOrEmpty($resolved)) {
        return $resolved
    }

    $sec = Read-Host $Prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}
