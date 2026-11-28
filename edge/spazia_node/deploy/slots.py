"""Dos directorios de versión por tipo con enlace atómico `current` (D-07, INV-12): sin particiones del sistema.

En Windows sin permiso de enlaces (solo el emulador) `current` es un archivo con el nombre de la ranura, también
sustituido de forma atómica.
"""

from __future__ import annotations

import os
import shutil
from pathlib import Path

SLOTS = ("slot-a", "slot-b")
CURRENT = "current"
_NO_PRIVILEGE = 1314  # ERROR_PRIVILEGE_NOT_HELD de Windows


class SlotStore:
    def __init__(self, root: Path) -> None:
        self.root = root

    def kind_dir(self, kind: str) -> Path:
        path = self.root / kind
        path.mkdir(parents=True, exist_ok=True)
        return path

    def slot_dir(self, kind: str, slot: str) -> Path:
        return self.kind_dir(kind) / slot

    def archive(self, kind: str, slot: str) -> Path:
        """El paquete descargado se conserva junto a la ranura para volver a verificarlo antes de una reversión."""
        return self.kind_dir(kind) / f"{slot}.tar"

    def current_slot(self, kind: str) -> str | None:
        link = self.kind_dir(kind) / CURRENT
        if link.is_symlink():
            name = Path(os.readlink(link)).name
        elif link.is_file():
            name = link.read_text(encoding="utf-8").strip()
        else:
            return None
        return name if name in SLOTS else None

    def current_dir(self, kind: str) -> Path | None:
        slot = self.current_slot(kind)
        return self.slot_dir(kind, slot) if slot else None

    def inactive_slot(self, kind: str) -> str:
        return SLOTS[1] if self.current_slot(kind) == SLOTS[0] else SLOTS[0]

    def clear(self, kind: str, slot: str) -> Path:
        """Vacía la ranura inactiva; nunca la vigente."""
        if slot == self.current_slot(kind):
            raise ValueError("no se vacía la ranura vigente")
        path = self.slot_dir(kind, slot)
        shutil.rmtree(path, ignore_errors=True)
        path.mkdir(parents=True)
        return path

    def switch(self, kind: str, slot: str | None) -> None:
        """Apunta `current` a la ranura (o lo quita: vuelve la versión instalada de fábrica)."""
        link = self.kind_dir(kind) / CURRENT
        if slot is None:
            link.unlink(missing_ok=True)
            return
        temporary = link.with_name(f"{CURRENT}.tmp")
        temporary.unlink(missing_ok=True)
        try:
            os.symlink(slot, temporary, target_is_directory=True)
        except OSError as error:
            if getattr(error, "winerror", None) != _NO_PRIVILEGE:
                raise
            temporary.write_text(slot, encoding="utf-8")
        os.replace(temporary, link)
