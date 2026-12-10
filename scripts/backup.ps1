<#
.SYNOPSIS
  Cópia de segurança do banco sysfati_local (somente leitura sobre o banco).
.DESCRIPTION
  Gera dump no formato custom do PostgreSQL (pg_dump -Fc) e um arquivo .sha256 ao lado. O destino padrão é
  %USERPROFILE%\Backups\SysFati, fora do repositório. Banco padrão: 127.0.0.1:5432/sysfati_local,
  com a mesma credencial de scripts\iniciar.ps1. Para testar o procedimento em uma instância isolada, informe
  -Banco/-Porta/-Usuario (senha em $env:PGPASSWORD).
#>
[CmdletBinding()]
param(
    [string]$Destino = (Join-Path $env:USERPROFILE 'Backups/SysFati'),
    [string]$Banco = 'sysfati_local',
    [int]$Porta = 5432,
    [string]$Usuario
)

$ErrorActionPreference = 'Stop'
$pgDump = Join-Path $env:ProgramFiles 'PostgreSQL/18/bin/pg_dump.exe'
if (-not (Test-Path -LiteralPath $pgDump)) { throw "pg_dump do PostgreSQL 18 não encontrado em $pgDump." }
if ($Banco -notmatch '^sysfati(_[a-z0-9_]+)?$') { throw "Somente bancos do SysFati (sysfati ou sysfati_*) são copiados: $Banco." }
if (-not $Usuario) {
    $credencialArquivo = Join-Path $env:LOCALAPPDATA 'SysFati/local-app.credential.xml'
    if (-not (Test-Path -LiteralPath $credencialArquivo)) { throw 'Credencial local SysFati ausente.' }
    $credencial = Import-Clixml -LiteralPath $credencialArquivo
    $Usuario = $credencial.UserName
    $senha = $credencial.GetNetworkCredential().Password
} else { $senha = $env:PGPASSWORD }

New-Item -ItemType Directory -Force -Path $Destino | Out-Null
$arquivo = Join-Path $Destino ("{0}-{1:yyyyMMdd-HHmmss}.dump" -f $Banco, (Get-Date))
$env:PGPASSWORD = $senha
try {
    & $pgDump -h 127.0.0.1 -p $Porta -U $Usuario -d $Banco -Fc --no-owner --no-acl -f $arquivo
    if ($LASTEXITCODE -ne 0) { Remove-Item -LiteralPath $arquivo -ErrorAction SilentlyContinue; throw 'pg_dump falhou; nenhum arquivo parcial foi mantido.' }
} finally { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }

$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $arquivo).Hash
Set-Content -LiteralPath "$arquivo.sha256" -Value "$hash  $(Split-Path $arquivo -Leaf)" -Encoding ascii
[pscustomobject]@{ Arquivo = $arquivo; Bytes = (Get-Item $arquivo).Length; SHA256 = $hash }
