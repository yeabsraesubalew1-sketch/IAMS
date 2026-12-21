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

function Resolve-IamsSecretValue {
    param(
        [Parameter(Mandatory = $true)][string]$EnvVarName,
        [Parameter(Mandatory = $true)][string]$Prompt,
        [string]$TomcatHome = ""
    )

    foreach ($scope in @("Process", "User", "Machine")) {
        $existing = [Environment]::GetEnvironmentVariable($EnvVarName, $scope)
        if (-not [string]::IsNullOrEmpty($existing)) {
            return $existing
        }
    }

    $loaded = Get-IamsSetEnvValues -TomcatHome $TomcatHome
    if ($loaded.Path -and $loaded.Values.ContainsKey($EnvVarName.ToUpperInvariant())) {
        $val = $loaded.Values[$EnvVarName.ToUpperInvariant()]
        if ($val) {
            Write-Host "Using $EnvVarName from '$($loaded.Path)'." -ForegroundColor DarkGray
            return $val
        }
    }

    $sec = Read-Host $Prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}
