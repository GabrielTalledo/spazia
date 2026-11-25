"""Publicador del nodo: interfaz con acuse. En F0 solo existe FilePublisher (JSONL); el enlace MQTT llega en F1."""

from __future__ import annotations

import json
from abc import ABC, abstractmethod
from pathlib import Path


class Publisher(ABC):
    @abstractmethod
    async def publish(self, topic: str, payload: dict) -> bool:
        """Publica y devuelve True solo si hubo acuse; False si el enlace está caído."""


class FilePublisher(Publisher):
    """Escribe una línea `{"topic", "payload"}` por mensaje; el acuse es la escritura completa."""

    def __init__(self, path: Path) -> None:
        self.path = path
        path.parent.mkdir(parents=True, exist_ok=True)

    async def publish(self, topic: str, payload: dict) -> bool:
        line = json.dumps({"topic": topic, "payload": payload}, ensure_ascii=False)
        with self.path.open("a", encoding="utf-8") as handle:
            handle.write(line + "\n")
        return True
