# Helpers shared by the scripts in docs/real-data/ (dot-sourced: . (Join-Path $PSScriptRoot "common.ps1")).
# Passwords never go on a command line or into a file: they come from an environment variable or a hidden prompt, and
# reach psql / pg_dump / pg_restore through PGPASSWORD for the duration of one call.

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path

function Step([string]$text) { Write-Host ""; Write-Host "== $text" -ForegroundColor Cyan }

function Secret([string]$envName, [string]$prompt) {
  $value = [Environment]::GetEnvironmentVariable($envName)
  if ($value) { return $value }
  $secure = Read-Host -AsSecureString $prompt
  $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
  try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
  finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

# Runs a PostgreSQL client program (psql, pg_dump, pg_restore) with the password in PGPASSWORD. Windows PowerShell 5.1
# turns every stderr line of a native program (even a NOTICE) into an error under "Stop", so the program is judged by
# its exit code instead. Returns its output lines (NOTICE lines dropped).
function Invoke-PgTool([string]$tool, [string]$password, [string[]]$arguments, [string]$stdin = $null) {
  $previous = $env:PGPASSWORD
  $env:PGPASSWORD = $password
  $previousPreference = $ErrorActionPreference
  $ErrorActionPreference = "Continue"
  try {
    if ($stdin) {
      $output = $stdin | & $tool @arguments 2>&1
    } else {
      $output = & $tool @arguments 2>&1
    }
    $lines = @($output | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) { throw "$tool failed (exit $LASTEXITCODE): $($lines -join ' ')" }
    return @($lines | Where-Object { -not $_.StartsWith("NOTICE:") })
  } finally {
    $ErrorActionPreference = $previousPreference
    $env:PGPASSWORD = $previous
  }
}

# psql: one query (or a file through $extra), unaligned tuples only, stops at the first error.
function Invoke-Psql([string]$pgHost, [int]$port, [string]$user, [string]$password, [string]$db, [string]$sql,
    [string[]]$extra = @()) {
  $arguments = @("-h", $pgHost, "-p", "$port", "-U", $user, "-d", $db, "-v", "ON_ERROR_STOP=1", "-q", "-t", "-A", "-X") +
    $extra
  return ((Invoke-PgTool "psql.exe" $password $arguments $sql) -join "`n").Trim()
}

# Every table of the schema with its exact row count, one "table<TAB>count" line each, sorted. The backup records it
# and the restore check compares it.
$CountsSql = @"
SELECT table_name || chr(9) || (xpath('/row/c/text()',
         query_to_xml(format('SELECT count(*) AS c FROM %I.%I', table_schema, table_name), false, true, '')))[1]::text
FROM information_schema.tables
WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
ORDER BY table_name;
"@

# A folder for copies of real data must be outside the repository (third-party and real data never go into Git).
function Assert-OutsideRepo([string]$path) {
  $full = [IO.Path]::GetFullPath($path).TrimEnd('\') + '\'
  $repo = $RepoRoot.TrimEnd('\') + '\'
  if ($full.StartsWith($repo, [StringComparison]::OrdinalIgnoreCase)) {
    throw "Refusing: $path is inside the repository ($RepoRoot). Real data and backups stay outside Git."
  }
}

# The newest migration in core/src/main/resources/db/migration (V<n>__name.sql), as a number.
function Get-NewestMigration {
  $versions = Get-ChildItem (Join-Path $RepoRoot "core\src\main\resources\db\migration") -Filter "V*__*.sql" |
    ForEach-Object { [int]($_.Name.Substring(1).Split("_")[0]) }
  return ($versions | Measure-Object -Maximum).Maximum
}
