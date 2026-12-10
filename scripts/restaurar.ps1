<#
.SYNOPSIS
  Restaura um backup do SysFati em um banco NOVO e confere a integridade.
.DESCRIPTION
  Nunca sobrescreve: aceita só nomes novos no padrão sysfati_* e recusa banco já existente, sysfati_local e os
  bancos de teste. Confere o SHA-256 do arquivo, cria o banco, executa pg_restore (--exit-on-error) e
  valida o histórico Flyway próprio do SysFati 1.0.0 (V1 `sysfati schema inicial`, nenhuma falha). Backups do
  histórico anterior (V1 a V22, até 10/12/2026) são recusados: restaure-os com o pacote anterior arquivado. A senha do usuário vem de $env:PGPASSWORD.
  Para usar o banco restaurado, aponte DB_URL para ele conscientemente; este script não altera sysfati_local.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Arquivo,
    [Parameter(Mandatory)][string]$Banco,
    [string]$Servidor = '127.0.0.1',
    [int]$Porta = 5432,
    [Parameter(Mandatory)][string]$Usuario
)

$ErrorActionPreference = 'Stop'
$bin = Join-Path $env:ProgramFiles 'PostgreSQL/18/bin'
if ($Banco -notmatch '^[a-z][a-z0-9_]{2,62}$') { throw 'Nome de banco inválido.' }
# Autorização explícita: só bancos novos com prefixo sysfati_, fora dos bancos em uso.
if ($Banco -notmatch '^sysfati_[a-z0-9_]+$' -or $Banco -match '^(sysfati_local|sysfati_test|sysfati_e2e)$') {
    throw "Banco protegido ou fora do padrão sysfati_*: $Banco. Restaure sempre em um banco novo."
}
$esperado = ((Get-Content -LiteralPath "$Arquivo.sha256" -Raw) -split '\s+')[0]
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $Arquivo).Hash -ne $esperado) { throw 'SHA-256 do backup não confere.' }
$historicoArquivo = & "$bin/pg_restore.exe" --data-only --table=flyway_schema_history -f - $Arquivo
if ($LASTEXITCODE -ne 0) { throw 'Não foi possível ler o histórico Flyway do backup.' }
if (-not ($historicoArquivo | Where-Object { $_ -match "^1\t1\tsysfati schema inicial\t" })) {
    throw 'O backup não pertence ao histórico próprio do SysFati 1.0.0 (V1 sysfati schema inicial); nada foi alterado. Backups anteriores à consolidação devem ser restaurados com o pacote anterior arquivado.'
}

$conexao = @('-h', $Servidor, '-p', $Porta, '-U', $Usuario)
$existe = & "$bin/psql.exe" @conexao -d postgres -Atc "select 1 from pg_database where datname = '$Banco'"
if ($LASTEXITCODE -ne 0) { throw 'Falha ao consultar o servidor.' }
if ($existe -eq '1') { throw "O banco $Banco já existe; nada foi alterado." }

& "$bin/createdb.exe" @conexao $Banco
if ($LASTEXITCODE -ne 0) { throw 'createdb falhou.' }
& "$bin/pg_restore.exe" @conexao -d $Banco --no-owner --no-acl --exit-on-error $Arquivo
if ($LASTEXITCODE -ne 0) { throw "pg_restore falhou; o banco $Banco ficou incompleto e deve ser descartado." }

$historico = & "$bin/psql.exe" @conexao -d $Banco -Atc "select coalesce(max(version::int) filter (where success), 0), count(*) filter (where not success), count(*) filter (where version = '1' and description = 'sysfati schema inicial' and success) from flyway_schema_history where version is not null"
$migracoes, $falhas, $inicial = "$historico".Split('|')
if ([int]$inicial -ne 1) { throw "O backup não pertence ao histórico próprio do SysFati 1.0.0 (V1 sysfati schema inicial). Backups anteriores à consolidação devem ser restaurados com o pacote anterior arquivado." }
if ([int]$falhas -ne 0) { throw "Histórico Flyway com $falhas migration(s) com falha." }
"Restaurado em $Banco ($Servidor`:$Porta): histórico Flyway na versão $migracoes conferido."
