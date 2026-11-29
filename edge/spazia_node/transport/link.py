"""Enlace del agente (R30, X-09): conecta, suscribe órdenes, publica con QoS 1 y reconecta sin dejar el bucle muerto.

Toda espera pasa por `clock.sleep`; la espera de reconexión es exponencial de 1 a 120 s con jitter completo (03 L585).
Si la red estaba caída al empezar la espera, se sondea cada `PROBE_EVERY_S` y se reintenta en cuanto vuelve: el tope
de 120 s protege al broker, pero no retrasa la reconexión tras un corte (PV-04: ≤ 60 s tras volver la red).
"""

from __future__ import annotations

import asyncio
import json
import random
from collections.abc import Awaitable, Callable
from datetime import timedelta

from ..hal.base import Clock
from ..publisher import Publisher
from .base import ALPN_MQTT, FALLBACK_PORT, MQTT_PORT, ConnectParams, Credentials, PublishRejectedError, Transport

MIN_DELAY_S = 1.0
MAX_DELAY_S = 120.0
FAILS_BEFORE_FALLBACK = 3
MAX_IN_FLIGHT = 10
PUBLISH_TIMEOUT_S = 30.0  # plazo del PUBACK: una publicación colgada no detiene el bucle del agente
PROBE_EVERY_S = 5.0  # sondeo de la red durante la espera; con el CONNECT queda muy por debajo de 60 s
TRIAL_STEP_S = 1.0  # cada cuánto se mira si la conexión con credenciales nuevas ya se estableció

MessageHandler = Callable[[str, bytes], Awaitable[None]]


def commands_topic(env: str, thing_name: str) -> str:
    return f"tesis-spazia/{env}/v1/{thing_name}/commands"


class Link(Publisher):
    def __init__(
        self,
        transport: Transport,
        clock: Clock,
        rng: random.Random,
        host: str,
        thing_name: str,
        *,
        env: str = "dev",
        extra_topics: tuple[str, ...] = (),
        on_message: MessageHandler | None = None,
        publish_timeout_s: float = PUBLISH_TIMEOUT_S,
    ) -> None:
        self.transport = transport
        self.clock = clock
        self.rng = rng
        self.host = host
        self.thing_name = thing_name
        self.env = env
        self.extra_topics = extra_topics
        self.handler = on_message
        self.publish_timeout_s = publish_timeout_s
        self.connected = False
        self.last_rejection: int | None = None  # código del último PUBACK de rechazo (no es caída del enlace)
        self.port = MQTT_PORT
        self.failures_on_port = 0
        self.attempts = 0
        self.delays: list[float] = []
        self._stopped = False
        self._lost = asyncio.Event()
        self._slots = asyncio.Semaphore(MAX_IN_FLIGHT)
        transport.on_disconnect = self._on_disconnect
        transport.on_message = self._on_message

    def _params(self) -> ConnectParams:
        alpn = ALPN_MQTT if self.port == FALLBACK_PORT else None
        return ConnectParams(self.host, self.port, alpn, self.thing_name)

    def _on_disconnect(self, *_cause: object) -> None:
        self.connected = False
        self._lost.set()

    async def _on_message(self, topic: str, payload: bytes) -> None:
        if self.handler is not None:
            await self.handler(topic, payload)

    def _next_delay(self) -> float:
        cap = min(MAX_DELAY_S, MIN_DELAY_S * 2 ** min(self.attempts, 10))
        return MIN_DELAY_S + self.rng.random() * (cap - MIN_DELAY_S)

    def _register_failure(self) -> None:
        self.attempts += 1
        self.failures_on_port += 1
        if self.failures_on_port >= FAILS_BEFORE_FALLBACK:
            self.port = FALLBACK_PORT if self.port == MQTT_PORT else MQTT_PORT
            self.failures_on_port = 0

    async def _connect_once(self) -> bool:
        try:
            await self.transport.connect(self._params())
            for topic in (commands_topic(self.env, self.thing_name), *self.extra_topics):
                await self.transport.subscribe(topic, 1)
        except Exception:
            self._register_failure()
            return False
        self.attempts = 0
        self.failures_on_port = 0
        self.connected = True
        self._lost.clear()
        return True

    async def run(self) -> None:
        """Mantiene el enlace hasta `stop()`; tras cualquier caída o `disconnect()` vuelve a conectar (X-09)."""
        while not self._stopped:
            if await self._connect_once():
                await self._lost.wait()
                await self._close_transport()  # el cliente caído se detiene antes de crear otro
                if self._stopped:
                    return
                await self.clock.sleep(MIN_DELAY_S + self.rng.random())  # evita el bucle cerrado si el enlace oscila
                await asyncio.sleep(0)
                continue
            delay = self._next_delay()
            self.delays.append(delay)
            await self._wait_or_network_back(delay)
            await asyncio.sleep(0)

    async def _wait_or_network_back(self, delay: float) -> None:
        """Espera `delay`; si al empezar la red no llegaba al broker, corta la espera en cuanto vuelve. Con la red
        disponible (p. ej. rechazo del broker) la espera es completa: el sondeo nunca acelera reintentos inútiles."""
        if await self._probe() is not False:
            await self.clock.sleep(delay)
            return
        left = delay
        while left > 0:
            step = min(PROBE_EVERY_S, left)
            await self.clock.sleep(step)
            left -= step
            if left > 0 and await self._probe():
                return

    async def _probe(self) -> bool | None:
        try:
            return await self.transport.reachable(self._params())
        except Exception:
            return False

    async def publish(self, topic: str, payload: dict) -> bool:
        """True solo con PUBACK; False sin enlace o ante cualquier error. Nunca lanza."""
        self.last_rejection = None
        if not self.connected:
            return False
        body = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        async with self._slots:
            try:
                await asyncio.wait_for(self.transport.publish(topic, body, 1), self.publish_timeout_s)
            except PublishRejectedError as exc:
                self.last_rejection = exc.reason_code
                return False  # el broker respondió: el enlace sigue y el mensaje queda pendiente (INV-01)
            except Exception:  # incluye el plazo vencido: se trata como enlace caído
                self.connected = False
                self._lost.set()
                return False
        return True

    async def try_credentials(self, credentials: Credentials, timeout_s: float) -> bool:
        """Reconecta con `credentials` (SPEC-027 R5); si no conecta en `timeout_s`, vuelve a las anteriores y `run()`
        reconecta con ellas: el nodo nunca queda con un certificado que no funciona (R6, INV-12)."""
        previous = self.transport.credentials
        self.transport.credentials = credentials
        await self.disconnect()
        deadline = self.clock.now() + timedelta(seconds=timeout_s)
        while self.clock.now() < deadline:
            await self.clock.sleep(TRIAL_STEP_S)
            if self.connected:
                return True
        self.transport.credentials = previous
        self.attempts = self.failures_on_port = 0  # el anterior funcionaba: se reintenta sin la espera acumulada
        return False

    async def disconnect(self) -> None:
        """Corta el enlace; `run()` lo restablece."""
        self.connected = False
        await self._close_transport()
        self._lost.set()

    async def _close_transport(self) -> None:
        try:
            await self.transport.disconnect()
        except Exception:  # noqa: S110 - un fallo al cerrar no debe impedir la reconexión
            pass

    async def stop(self) -> None:
        self._stopped = True
        await self.disconnect()
