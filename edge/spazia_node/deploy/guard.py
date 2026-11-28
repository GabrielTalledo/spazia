"""Guarda de arranque (INV-12): vuelve a la versión anterior si la nueva no llega a resolver su salud.

Corre antes del servicio y desde la instalación base (`ExecStartPre`), para cubrir una versión del agente que no
importa. Uso: python -m spazia_node.deploy.guard --data /var/lib/spazia-node
"""

from __future__ import annotations

import argparse
from pathlib import Path

from .activation import MAX_ATTEMPTS, revert
from .slots import SlotStore
from .state import ARTIFACTS_DIR, DeployState


def guard(data_dir: Path) -> bool:
    """Cuenta el arranque de una versión pendiente; True si con él se volvió a la anterior."""
    root = data_dir / ARTIFACTS_DIR
    state = DeployState(root)
    pending = state["pending"]
    if state.corrupt or pending is None or pending["reverted"] or not pending["switched"]:
        return False
    pending["boots"] += 1
    state.save()
    if pending["boots"] <= MAX_ATTEMPTS:
        return False
    revert(state, SlotStore(root))
    return True


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="spazia_node.deploy.guard", description="Guarda de arranque del despliegue")
    parser.add_argument("--data", type=Path, default=Path("/var/lib/spazia-node"))
    if guard(parser.parse_args(argv).data):
        print("la versión nueva no arrancó: se volvió a la anterior")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
