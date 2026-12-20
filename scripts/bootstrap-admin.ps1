param(
    [ValidateSet("issue-challenge", "create-admin")]
    [string]$Mode = "issue-challenge",
    [string]$DbHost = "127.0.0.1",
    [int]$DbPort = 3306,
    [string]$DbName = "iams",
    [string]$RuntimeUser = "iams_runtime"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
Push-Location $RepoRoot

function ConvertFrom-SecurePlain([Security.SecureString]$sec) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

try {
    $warClasses = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\classes"
    $warLib = Join-Path $RepoRoot "iams-server\target\iams-server\WEB-INF\lib\*"
    if (-not (Test-Path $warClasses)) {
        throw "Build artifacts missing. Run '.\scripts\start-server.ps1 -Build' first."
    }

    if (-not $env:IAMS_DB_PASSWORD) {
        $secPass = Read-Host "Enter MySQL password for '$RuntimeUser'" -AsSecureString
        $env:IAMS_DB_PASSWORD = ConvertFrom-SecurePlain $secPass
    }
    $env:IAMS_DB_URL = "jdbc:mysql://${DbHost}:${DbPort}/${DbName}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8"
    $env:IAMS_DB_USER = $RuntimeUser

    & java -cp "$warClasses;$warLib" et.edu.dbu.iams.server.auth.BootstrapAdminCommand $Mode
    if ($LASTEXITCODE -ne 0) { throw "Bootstrap command failed." }
}
finally {
    Pop-Location
}
