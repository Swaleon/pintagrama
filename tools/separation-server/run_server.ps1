# Arranca el servicio de separación de Pintagrama en este ordenador.
#
# La primera vez crea un entorno de Python en la carpeta .venv e instala lo necesario (PyTorch y Demucs ocupan
# varios GB). Después solo arranca el servicio. Los argumentos extra se pasan a server.py, por ejemplo:
#     .\run_server.ps1 --port 9000 --device cpu
$ErrorActionPreference = "Stop"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$venv = Join-Path $here ".venv"
$python = Join-Path $venv "Scripts\python.exe"

if (-not (Test-Path $python)) {
    # Demucs funciona con Python 3.9 a 3.12 (no con 3.13 ni 3.14). Se usa la primera versión compatible que haya.
    $found = $null
    foreach ($v in "3.11", "3.10", "3.12", "3.9") {
        & py "-$v" --version 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $found = $v; break }
    }
    if (-not $found) {
        Write-Host "No encuentro Python 3.9-3.12. Instala uno (por ejemplo: winget install Python.Python.3.11) y vuelve a ejecutar."
        exit 1
    }
    Write-Host "Creando el entorno con Python $found..."
    & py "-$found" -m venv $venv
    & $python -m pip install --upgrade pip
    Write-Host "Instalando el servicio y Demucs (puede tardar y descargar varios GB)..."
    & $python -m pip install -r (Join-Path $here "requirements.txt") -r (Join-Path $here "requirements-demucs.txt")
}

& $python (Join-Path $here "server.py") @args
