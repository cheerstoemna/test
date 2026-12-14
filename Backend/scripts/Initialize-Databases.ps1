param([switch]$SkipDocker)
$ErrorActionPreference = 'Stop'
$backend = Split-Path $PSScriptRoot -Parent
$compose = Join-Path $backend 'docker-compose.yml'
$secrets = Join-Path $backend '.runtime/incident-postgres'
New-Item -ItemType Directory -Force -Path $secrets | Out-Null

# Existing passwords and all named volumes are preserved on repeated setup.
foreach ($name in @('admin-password', 'app-password', 'pgadmin-password')) {
    $path = Join-Path $secrets "$name.txt"
    if (!(Test-Path $path)) {
        $bytes = New-Object byte[] 32
        $random = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $random.GetBytes($bytes) } finally { $random.Dispose() }
        [IO.File]::WriteAllText($path, [BitConverter]::ToString($bytes).Replace('-', ''))
    }
}
function Get-Setting([string]$Name, [string]$Default) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ([string]::IsNullOrWhiteSpace($value)) { return $Default }
    return $value
}
if (!$SkipDocker) {
    # docker writes progress to stderr; Windows PowerShell 5.1 would stop on it, so rely on the exit code only.
    $ErrorActionPreference = 'Continue'
    & docker compose -f $compose up -d --wait resource-db
    $dockerExit = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($dockerExit) { throw 'Project PostgreSQL could not start on 5432. Keep the separate Windows PostgreSQL service stopped.' }
}

$incidentPassword = [IO.File]::ReadAllText((Join-Path $secrets 'app-password.txt')).Trim()
$definitions = @(
    @{ Database = 'resource_db'; User = (Get-Setting 'RESOURCE_DB_USER' 'reverde'); Password = (Get-Setting 'RESOURCE_DB_PASSWORD' 'reverde') },
    @{ Database = 'forest_db'; User = (Get-Setting 'FOREST_DB_USER' 'reverde'); Password = (Get-Setting 'FOREST_DB_PASSWORD' 'reverde') },
    @{ Database = 'volunteer_db'; User = (Get-Setting 'VOLUNTEER_DB_USER' 'reverde'); Password = (Get-Setting 'VOLUNTEER_DB_PASSWORD' 'reverde') },
    @{ Database = 'fire_risk_db'; User = (Get-Setting 'DB_USERNAME' 'fire_risk'); Password = (Get-Setting 'DB_PASSWORD' 'fire_risk_dev') },
    @{ Database = 'recovery_db'; User = (Get-Setting 'RECOVERY_DB_USERNAME' 'recovery_app'); Password = (Get-Setting 'RECOVERY_DB_PASSWORD' 'recovery') },
    @{ Database = 'auth_db'; User = (Get-Setting 'AUTH_DB_USER' 'auth_app'); Password = (Get-Setting 'AUTH_DB_PASSWORD' 'auth_dev') },
    @{ Database = 'incident_db'; User = (Get-Setting 'INCIDENT_DB_USER' 'incident_app'); Password = (Get-Setting 'INCIDENT_DB_PASSWORD' $incidentPassword) }
)
$sql = @()
$dockerArgs = @('compose', '-f', $compose, 'exec', '-T')
$previous = @{}
try {
    for ($index = 0; $index -lt $definitions.Count; $index++) {
        $definition = $definitions[$index]
        $userKey = "REVERDE_SETUP_${index}_USER"
        $passwordKey = "REVERDE_SETUP_${index}_PASSWORD"
        foreach ($key in @($userKey, $passwordKey)) {
            $previous[$key] = [Environment]::GetEnvironmentVariable($key)
            $dockerArgs += @('-e', $key)
        }
        [Environment]::SetEnvironmentVariable($userKey, $definition.User)
        [Environment]::SetEnvironmentVariable($passwordKey, $definition.Password)
        $userVar = "db${index}_user"
        $passwordVar = "db${index}_password"
        $database = $definition.Database
        $sql += "\getenv $userVar $userKey"
        $sql += "\getenv $passwordVar $passwordKey"
        $sql += "SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'$userVar', :'$passwordVar') WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'$userVar') \gexec"
        $sql += "SELECT format('CREATE DATABASE %I OWNER %I', '$database', :'$userVar') WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = '$database') \gexec"
        $sql += "\connect $database"
        $sql += "REVOKE ALL ON DATABASE $database FROM PUBLIC;"
        $sql += "SELECT format('GRANT CONNECT ON DATABASE %I TO %I', '$database', :'$userVar') \gexec"
        $sql += "SELECT format('ALTER SCHEMA public OWNER TO %I', :'$userVar') \gexec"
    }
    $dockerArgs += @('resource-db', 'psql', '-U', 'reverde', '-d', 'postgres', '-v', 'ON_ERROR_STOP=1')
    $ErrorActionPreference = 'Continue'
    ($sql -join "`n") | & docker @dockerArgs
    $provisionExit = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($provisionExit) { throw 'Database provisioning failed; existing databases were not dropped.' }
} finally {
    foreach ($key in $previous.Keys) { [Environment]::SetEnvironmentVariable($key, $previous[$key]) }
}

$local = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.reverde'
New-Item -ItemType Directory -Force -Path $local | Out-Null
$connection = Join-Path $local 'incident-db.properties'
if ((Test-Path $connection) -and !(Test-Path "$connection.before-shared-setup")) {
    Copy-Item -LiteralPath $connection -Destination "$connection.before-shared-setup"
}
$incidentUser = $definitions[-1].User
$incidentPassword = $definitions[-1].Password
$properties = "incident.db.url=jdbc:postgresql://127.0.0.1:5432/incident_db`nincident.db.username=$incidentUser`nincident.db.password=$incidentPassword`n"
[IO.File]::WriteAllText($connection, $properties, [Text.UTF8Encoding]::new($false))
Write-Output 'Project PostgreSQL: localhost:5432. All seven databases are ready; existing rows and passwords were preserved.'
