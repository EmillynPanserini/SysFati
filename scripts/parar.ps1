<#
.SYNOPSIS
  Encerra o SysFati iniciado por scripts\iniciar.ps1.
.DESCRIPTION
  Usa somente o PID registrado em target\run\sysfati.pid e confere que a linha de comando é a do JAR SysFati;
  nunca encerra outros processos Java.
#>
$ErrorActionPreference = 'Stop'
$raiz = Split-Path $PSScriptRoot -Parent
$pidArquivo = Join-Path $raiz 'target/run/sysfati.pid'
if (-not (Test-Path -LiteralPath $pidArquivo)) { 'Nenhum SysFati registrado por iniciar.ps1.'; return }

$id = [int](Get-Content -LiteralPath $pidArquivo -Raw)
$processo = Get-CimInstance Win32_Process -Filter "ProcessId=$id"
if (-not $processo) {
    Remove-Item -LiteralPath $pidArquivo
    "O processo $id já não existe."
    return
}
if ($processo.CommandLine -notmatch 'sysfati-1\.0\.0\.jar') {
    throw "O PID $id não pertence ao SysFati; nada foi encerrado."
}
Stop-Process -Id $id
Wait-Process -Id $id -Timeout 30 -ErrorAction SilentlyContinue
Remove-Item -LiteralPath $pidArquivo
"SysFati encerrado (PID $id)."
