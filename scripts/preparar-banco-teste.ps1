<#
.SYNOPSIS
  Prepara (operação administrativa) a instância PostgreSQL isolada de testes do SysFati.
.DESCRIPTION
  Executado uma vez pelo administrador da instância isolada (padrão: sysfati_test_runner em 127.0.0.1:18473).
  - Cria ou ajusta o papel restrito sysfati_teste: LOGIN, sem SUPERUSER, CREATEDB, CREATEROLE, REPLICATION, BYPASSRLS.
  - Cria o banco sysfati_test pertencente a sysfati_teste (com -Recriar, descarta e recria SOMENTE sysfati_test).
  - Revoga CONNECT de PUBLIC nos demais bancos sysfati_* da instância, para que sysfati_teste só alcance sysfati_test.
  Não altera o papel administrativo, nem papéis ou bancos de outros projetos. Recusa a porta 5432 (instância oficial).
  A senha do administrador vem de $env:PGPASSWORD; a do papel de teste é solicitada.
#>
[CmdletBinding()]
param(
    [int]$Porta = 18473,
    [string]$Administrador = 'sysfati_test_runner',
    [securestring]$SenhaTeste,
    [switch]$Recriar
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
if ($Porta -eq 5432) { throw 'A porta 5432 é a instância oficial; use a instância isolada de testes.' }
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
$conexao = @('-X', '-w', '-h', '127.0.0.1', '-p', $Porta, '-U', $Administrador, '-v', 'ON_ERROR_STOP=1', '-At')

$senha = if ($SenhaTeste) { $SenhaTeste } else { Read-Host 'Senha do papel sysfati_teste' -AsSecureString }
$texto = [pscredential]::new('x', $senha).GetNetworkCredential().Password.Replace("'", "''")
$papel = @"
DO `$`$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sysfati_teste') THEN CREATE ROLE sysfati_teste LOGIN; END IF;
END
`$`$;
ALTER ROLE sysfati_teste LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '$texto';
"@
$papel | & $psql @conexao -d postgres -q
if ($LASTEXITCODE -ne 0) { throw 'Falha ao preparar o papel sysfati_teste.' }
$texto = $null

if ($Recriar) {
    & $psql @conexao -d postgres -c 'DROP DATABASE IF EXISTS sysfati_test WITH (FORCE)'
    if ($LASTEXITCODE -ne 0) { throw 'Falha ao descartar sysfati_test.' }
}
$existe = & $psql @conexao -d postgres -c "SELECT 1 FROM pg_database WHERE datname = 'sysfati_test'"
if ($existe -ne '1') {
    & $psql @conexao -d postgres -c 'CREATE DATABASE sysfati_test OWNER sysfati_teste'
} else {
    & $psql @conexao -d postgres -c 'ALTER DATABASE sysfati_test OWNER TO sysfati_teste'
}
if ($LASTEXITCODE -ne 0) { throw 'Falha ao preparar o banco sysfati_test.' }

$outros = & $psql @conexao -d postgres -c "SELECT datname FROM pg_database WHERE datname ~ '^sysfati_' AND datname <> 'sysfati_test'"
foreach ($banco in @($outros | Where-Object { $_ })) {
    & $psql @conexao -d postgres -c "REVOKE CONNECT ON DATABASE `"$banco`" FROM PUBLIC" | Out-Null
}
& $psql @conexao -d postgres -c "SELECT rolname, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls FROM pg_roles WHERE rolname = 'sysfati_teste'"
