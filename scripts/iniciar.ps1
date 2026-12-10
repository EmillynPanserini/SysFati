<#
.SYNOPSIS
  Inicia o SysFati 1.0.0 em segundo plano, sobre o banco exclusivo sysfati_local.
.DESCRIPTION
  Destino fixo: 127.0.0.1:5432/sysfati_local. Credencial lida de %LOCALAPPDATA%\SysFati\local-app.credential.xml
  (Export-Clixml de um PSCredential do papel dedicado). Recusa iniciar se a porta estiver ocupada.
  PID e log ficam em target\run. Encerre com scripts\parar.ps1. Use -PrimeiroPlano para ver o log no console.
#>
[CmdletBinding()]
param([int]$Porta = 8081, [switch]$PrimeiroPlano)

$ErrorActionPreference = 'Stop'
$raiz = Split-Path $PSScriptRoot -Parent
$jar = Join-Path $raiz 'target/sysfati-1.0.0.jar'
$run = Join-Path $raiz 'target/run'
$pidArquivo = Join-Path $run 'sysfati.pid'
$credencialArquivo = Join-Path $env:LOCALAPPDATA 'SysFati/local-app.credential.xml'

if (-not (Test-Path -LiteralPath $jar)) { throw "Pacote ausente: $jar. Gere com scripts\package-prod.ps1." }
if (-not (Test-Path -LiteralPath $credencialArquivo)) { throw 'Credencial local SysFati ausente. Configure o banco exclusivo antes de iniciar.' }
if (Get-NetTCPConnection -LocalPort $Porta -State Listen -ErrorAction SilentlyContinue) {
    throw "A porta $Porta já está em uso. Se for o SysFati, use scripts\parar.ps1."
}

$credencial = Import-Clixml -LiteralPath $credencialArquivo
$env:DB_URL = 'jdbc:postgresql://127.0.0.1:5432/sysfati_local'
$env:DB_USERNAME = $credencial.UserName
$env:DB_PASSWORD = $credencial.GetNetworkCredential().Password
$argumentos = @('-jar', $jar, '--spring.profiles.active=local', '--server.address=127.0.0.1', "--server.port=$Porta")
try {
    if ($PrimeiroPlano) {
        & java @argumentos
        exit $LASTEXITCODE
    }
    New-Item -ItemType Directory -Force -Path $run | Out-Null
    $log = Join-Path $run 'sysfati.log'
    $processo = Start-Process java -ArgumentList $argumentos -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput $log -RedirectStandardError (Join-Path $run 'sysfati.err.log')
    Set-Content -LiteralPath $pidArquivo -Value $processo.Id -Encoding ascii
} finally {
    # A senha só existe no ambiente do processo Java; remove do shell atual.
    Remove-Item Env:DB_PASSWORD -ErrorAction SilentlyContinue
}

for ($i = 0; $i -lt 90; $i++) {
    if ($processo.HasExited) { throw "O SysFati encerrou durante a inicialização. Veja $log." }
    if (Get-NetTCPConnection -LocalPort $Porta -State Listen -OwningProcess $processo.Id -ErrorAction SilentlyContinue) {
        "SysFati iniciado (PID $($processo.Id)) em http://127.0.0.1:$Porta"
        return
    }
    Start-Sleep -Seconds 1
}
throw "O SysFati não abriu a porta $Porta em 90 s. Veja $log."
