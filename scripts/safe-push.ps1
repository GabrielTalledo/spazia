# Único camino para subir una rama desde PowerShell: corre los nueve pasos de tools/verify/safe_push.py y se
# detiene en el primer fallo. Uso: scripts/safe-push.ps1 [--remote NOMBRE] [--check-only]
$root = Split-Path -Parent $PSScriptRoot
$python = $null
foreach ($name in "python", "python3") {
    $command = Get-Command $name -ErrorAction SilentlyContinue
    if ($command) {
        & $command.Source -c "import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)" 2>$null
        if ($LASTEXITCODE -eq 0) {
            $python = $command.Source
            break
        }
    }
}
if (-not $python) {
    [Console]::Error.WriteLine("safe-push: se necesita Python 3.9 o superior en el PATH.")
    exit 1
}
& $python -X utf8 (Join-Path $root "tools/verify/safe_push.py") @args
exit $LASTEXITCODE
