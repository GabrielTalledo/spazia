"""Lado del nodo del *Shadow* con nombre `zones` (FE-66, ADR-0024 P1, CFL-003, contrato zones-shadow v1).

El deseado es zone-set/1; el nodo lo valida, lo guarda (`ZoneStore`) y reporta `{zones_version}` del último conjunto
válido. Ante una `delta` pide el documento completo (`get`), como describe el contrato. Pide `get` al arrancar y al
reconectar, y publica con el mismo cubo de fichas que el *Shadow* `config` (pico de R27).
Como `reported` solo lleva `zones_version`, IoT Core publica una `delta` tras cada reporte aunque el nodo esté al día
(los demás campos de zone-set/1 nunca se reportan): esa `delta` sin `zones_version` se ignora para no entrar en el
vaivén `update` → `delta` → `get` → `update` que acaparaba el cubo y frenaba la cola de datos (EV-103).
"""

from __future__ import annotations

import asyncio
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
        self._lock = asyncio.Lock()
        if store.latest() is not None:
            self.due.append("update")

    @property
    def pending(self) -> bool:
        """Hay algo por publicar y ningún rechazo lo aplaza: el agente acorta su espera para enviarlo."""
        return bool(self.due) and self.retry.ready()

    def for_version(self, wanted: int) -> ZoneSet | None:
        return self.store.for_version(wanted)

    async def on_message(self, topic: str, payload: bytes) -> None:
        """Ruta del despachador para `get/accepted` y `update/delta` del Shadow `zones`."""
        if topic == zones_topic(self.thing, "update/delta"):
            if (step := self._delta_step(payload)) is not None:
                self._want(step)
        elif topic == zones_topic(self.thing, "get/accepted"):
            self._on_document(payload)
        await self.pump()

    def _delta_step(self, payload: bytes) -> str | None:
        """Qué pide una `delta`: `get` si la versión deseada no está guardada, `update` si está guardada pero el
        reportado quedó atrás, y nada si no trae `zones_version` (reportado y deseado ya coinciden en la versión)."""
        try:
            state = json.loads(payload)["state"]
        except (ValueError, KeyError, TypeError):
            return "get"  # sin cuerpo legible: se pide el documento, como dice el contrato
        latest = self.store.latest()
        if not isinstance(state, dict) or latest is None:
            return "get"
        if "zones_version" not in state:
            return None
        return "update" if state["zones_version"] == latest.version else "get"

    def _on_document(self, payload: bytes) -> None:
        try:
            doc = json.loads(payload)
            desired = doc["state"]["desired"]
        except (ValueError, KeyError, TypeError):
            return  # sin deseado todavía: no hay nada que aplicar
        try:
            zone_set = self.store.put(desired)
        except ZoneSetError as error:  # un conjunto inválido no se aplica ni se guarda; sigue el anterior
            self.error = str(error)[:280]
            return
        self.error = None
        reported = (doc["state"].get("reported") or {}) if isinstance(doc["state"], dict) else {}
        if not isinstance(reported, dict) or reported.get("zones_version") != zone_set.version:
            self._want("update")  # ya reportada: repetirla solo provoca otra `delta`

    def _want(self, step: str) -> None:
        if step not in self.due:
            self.due.append(step)

    def relink(self) -> None:
        """Tras un corte: volver a pedir el documento y a reportar lo guardado."""
        self.due = ["get", "update"] if self.store.latest() is not None else ["get"]
        self.retry.reset()

    async def pump(self) -> bool:
        """Publica lo pendiente mientras haya fichas; False solo si el enlace cayó (un rechazo aplaza el reintento).

        Un envío a la vez y como mucho lo que estaba pendiente al entrar: lo que agreguen las respuestas que llegan
        durante la espera del PUBACK sale en el paso siguiente, después de la cola de datos (nunca un bucle sin fin).
        """
        if self._lock.locked():
            return True
        async with self._lock:
            budget = len(self.due)
            while budget and self.due and self.retry.ready() and self.bucket.try_take():
                budget -= 1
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
