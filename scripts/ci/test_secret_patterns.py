"""Prueba del escaneo de secretos (X-16): un valor falso se rechaza y un texto inocuo pasa.

Los valores falsos se arman en tiempo de ejecución para que este archivo no dispare el propio escáner.
Uso: python -X utf8 scripts/ci/test_secret_patterns.py
"""
from __future__ import annotations

import pathlib
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[2]
CHECK = ROOT / "tools" / "policy" / "check_terms.py"
LIST = ROOT / "tools" / "policy" / "secret-patterns.txt"

FAKES = {
    "clave de acceso de AWS": "AK" + "IA" + "ABCDEFGHIJKLMNOP",
    "clave privada": "-----BEGIN " + "RSA PRIVATE KEY-----",
    "token de GitHub": "gh" + "p_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8",
    "cadena de conexión": "postgres" + "://usuario:" + "claveReal123@host/base",
    "valor secreto": "api_" + 'key = "' + "A1b2C3d4E5f6G7h8I9j0" + '"',
}
CLEAN = "texto sin credenciales; DATABASE_URL=postgresql://spazia:${SPAZIA_DB_PASSWORD}@localhost/spazia"


def scan(content: str) -> int:
    with tempfile.TemporaryDirectory() as tmp:
        target = pathlib.Path(tmp) / "muestra.txt"
        target.write_text(content, encoding="utf-8")
        result = subprocess.run([sys.executable, "-X", "utf8", str(CHECK), "--list", str(LIST), str(target)],
                                capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
        return result.returncode


def main() -> int:
    failures = []
    for name, value in FAKES.items():
        if scan(value + "\n") == 0:
            failures.append(f"no se rechazó: {name}")
    if scan(CLEAN + "\n") != 0:
        failures.append("se rechazó un texto inocuo")
    print(f"test_secret_patterns: {len(FAKES) + 1} casos, {len(failures)} fallos")
    for item in failures:
        print(f"  {item}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
