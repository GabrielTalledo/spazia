"""Lado del nodo del *Shadow* con nombre `zones` (FE-66, ADR-0024 P1, CFL-003, contrato zones-shadow v1).

El deseado es zone-set/1; el nodo lo valida, lo guarda (`ZoneStore`) y reporta `{zones_version}` del último conjunto
válido. Ante una `delta` pide el documento completo (`get`), como describe el contrato. Pide `get` al arrancar y al
reconectar, y publica con el mismo cubo de fichas que el *Shadow* `config` (pico de R27).
"""

from __future__ import annotations

import json

from ..retry import Backoff, rejection_of
from .zone_set import ZoneSet, ZoneSetError, ZoneStore


def zones_topic(thing: str, suffix: str) -> str:
    return f"$aws/things/{thing}/shadow/name/zones/{suffix}"


def subscriptions(thing: str) -> tuple[str, str]:
    """Tópicos a los que se suscribe el nodo: documento completo y diferencias."""
    return zones_topic(thing, "get/accepted"), zones_topic(thing, "update/delta")


class ZonesShadow:
    """Recibe, valida y guarda el conjunto de zonas; deja pendientes `get` y `update` y los publica con `pump`."""

    def __init__(self, thing: str, store: ZoneStore, publisher, bucket, clock=None) -> None:
        self.thing = thing
        self.retry = Backoff(clock)  # PUBACK de rechazo (p. ej. política sin `zones`): espera con tope, sin bucle
        self.store = store
        self.publisher = publisher
        self.bucket = bucket
        self.due: list[str] = ["get"]
        self.error: str | None = None  # motivo del último documento rechazado (solo diagnóstico local)
        if store.latest() is not None:
            self.due.append("update")

    def for_version(self, wanted: int) -> ZoneSet | None:
        return self.store.for_version(wanted)

    async def on_message(self, topic: str, payload: bytes) -> None:
        """Ruta del despachador para `get/accepted` y `update/delta` del Shadow `zones`."""
        if topic == zones_topic(self.thing, "update/delta"):
            self._want("get")
        elif topic == zones_topic(self.thing, "get/accepted"):
            self._on_document(payload)
        await self.pump()

    def _on_document(self, payload: bytes) -> None:
        try:
            doc = json.loads(payload)
            desired = doc["state"]["desired"]
        except (ValueError, KeyError, TypeError):
            return  # sin deseado todavía: no hay nada que aplicar
        try:
            self.store.put(desired)
        except ZoneSetError as error:  # un conjunto inválido no se aplica ni se guarda; sigue el anterior
            self.error = str(error)[:280]
            return
        self.error = None
        self._want("update")

    def _want(self, step: str) -> None:
        if step not in self.due:
            self.due.append(step)

    def relink(self) -> None:
        """Tras un corte: volver a pedir el documento y a reportar lo guardado."""
        self.due = ["get", "update"] if self.store.latest() is not None else ["get"]
        self.retry.reset()

    async def pump(self) -> bool:
        """Publica lo pendiente mientras haya fichas; False solo si el enlace cayó (un rechazo aplaza el reintento)."""
        while self.due and self.retry.ready() and self.bucket.try_take():
            step = self.due[0]
            topic = zones_topic(self.thing, step)
            if not await self.publisher.publish(topic, self._payload(step)):
                if (code := rejection_of(self.publisher)) is None:
                    return False
                self.retry.reject(topic, code)
                return True
            self.retry.reset()
            if step in self.due:
                self.due.remove(step)
        return True

    def _payload(self, step: str) -> dict:
        if step == "get":
            return {}
        latest = self.store.latest()
        return {"state": {"reported": {"zones_version": latest.version}}} if latest else {}
