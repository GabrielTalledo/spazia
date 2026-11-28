"""Estado local del despliegue (SPEC-023 §2.1 G): `deploy_state.json` escrito de forma atómica.

`highest_counter` es la defensa contra la repetición: si el archivo está ilegible no se acepta nada (falla cerrada).
"""

from __future__ import annotations

import json
import os
from pathlib import Path

ARTIFACTS_DIR = "artifacts"  # bajo el directorio de datos del servicio
STATE_FILE = "deploy_state.json"
KINDS = ("model", "agent")


def _empty() -> dict:
    return {
        "highest_counter": dict.fromkeys(KINDS, 0),
        "active": dict.fromkeys(KINDS),
        "previous": dict.fromkeys(KINDS),
        "pending": None,  # versión conmutada que espera la comprobación de salud
        "last_job": None,  # último resultado, para repetirlo sin volver a ejecutar
    }


class DeployState:
    def __init__(self, root: Path) -> None:
        self.path = root / STATE_FILE
        self.corrupt = False
        self.data = _empty()
        if self.path.exists():
            try:
                loaded = json.loads(self.path.read_text(encoding="utf-8"))
                if not isinstance(loaded, dict) or not set(self.data) <= set(loaded):
                    raise ValueError("faltan claves")
                self.data = loaded
            except (OSError, ValueError):
                self.corrupt = True

    def __getitem__(self, key: str):
        return self.data[key]

    def __setitem__(self, key: str, value: object) -> None:
        self.data[key] = value

    def save(self) -> None:
        """Temporal, `fsync` y renombrado: un corte deja el estado anterior o el nuevo, nunca uno a medias."""
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.path.with_suffix(".tmp")
        with temporary.open("w", encoding="utf-8") as handle:
            json.dump(self.data, handle)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(temporary, self.path)
