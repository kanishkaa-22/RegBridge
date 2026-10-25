<#
.SYNOPSIS
  Backs up the real database (regbridge) with pg_dump as its owner, into a timestamped file outside the repository.

.DESCRIPTION
  Writes three files into -OutDir (default %USERPROFILE%\RegBridge-backups; refused if it is inside the repository):
    regbridge-<yyyy-MM-dd_HHmmss>.dump    pg_dump custom format with --create (the database's own settings, e.g.
                                          regbridge.data_kind = 'real', come back with a restore)
    ....dump.sha256                       its SHA-256, so a copy can be checked later
    ....dump.counts                       every table's exact row count, taken right after the dump; the restore
                                          check compares them (take backups while nobody is working: counts taken
                                          during writes can differ from the dump)
  Only regbridge, and only while it says regbridge.data_kind = 'real'. Read-only: nothing in the database changes.
  Prove a backup with docs\real-data\restore-check.ps1 (a throwaway database in Docker).

  The owner's password: FLYWAY_PASSWORD if set, otherwise a hidden prompt; never in a file or on a command line.
  Needs the PostgreSQL 18 client tools (pg_dump, psql) on PATH.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\real-data\backup-real.ps1
#>
[CmdletBinding()]
param(
  [string]$PgHost = "localhost",
  [int]$PgPort = 5432,
  [string]$OutDir = (Join-Path $env:USERPROFILE "RegBridge-backups")
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "common.ps1")

# Not a parameter on purpose: this script is for the real database only.
$Database = "regbridge"
$Owner = "regbridge_owner"

Assert-OutsideRepo $OutDir
$ownerPassword = Secret "FLYWAY_PASSWORD" "Password of $Owner"

Step "Checking $Database"
$kind = Invoke-Psql $PgHost $PgPort $Owner $ownerPassword $Database "SELECT current_setting('regbridge.data_kind', true);"
if ($kind -ne "real") {
  throw "Refusing: $Database says regbridge.data_kind = '$kind', not 'real' (setup.md, step 1)."
}
Write-Host "regbridge.data_kind = real"

Step "Dumping"
New-Item -ItemType Directory -Force $OutDir | Out-Null
$file = Join-Path $OutDir ("$Database-" + (Get-Date -Format "yyyy-MM-dd_HHmmss") + ".dump")
Invoke-PgTool "pg_dump.exe" $ownerPassword @("-h", $PgHost, "-p", "$PgPort", "-U", $Owner, "--format=custom",
  "--create", "--file=$file", $Database) | Out-Null
$hash = (Get-FileHash -Algorithm SHA256 $file).Hash.ToLowerInvariant()
Set-Content -Encoding ascii -Path "$file.sha256" -Value "$hash  $(Split-Path $file -Leaf)"
$counts = Invoke-Psql $PgHost $PgPort $Owner $ownerPassword $Database $CountsSql
Set-Content -Encoding ascii -Path "$file.counts" -Value $counts
$size = [math]::Round((Get-Item $file).Length / 1KB, 1)
$rows = ($counts -split "`n" | ForEach-Object { [long]($_.Split("`t")[1]) } | Measure-Object -Sum).Sum

Write-Host "backup:  $file ($size KB, $rows rows in $(($counts -split "`n").Count) tables)"
Write-Host "sha256:  $hash"
Write-Host "Prove it: powershell -ExecutionPolicy Bypass -File docs\real-data\restore-check.ps1 -Dump `"$file`""
