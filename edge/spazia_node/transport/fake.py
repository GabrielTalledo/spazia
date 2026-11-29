"""Doble del transporte para pruebas (ADR-0005 §7): broker en memoria con caída y mensajes entrantes."""

from __future__ import annotations

import asyncio
import inspect

from .base import ConnectParams, Credentials, Transport


class FakeTransport(Transport):
    def __init__(self) -> None:
        self.up = True  # con False, connect y publish fallan
        self.fail_ports: set[int] = set()
        self.connected = False
        self.connect_log: list[ConnectParams] = []
        self.rejected_credentials: set[Credentials] = set()  # el broker rechaza estos certificados (SPEC-027 R6)
        self.published: list[tuple[str, bytes, int]] = []
        self.subscriptions: list[tuple[str, int]] = []
        self.in_flight = 0
        self.max_in_flight = 0

    async def connect(self, params: ConnectParams) -> None:
        self.connect_log.append(params)
        if not self.up or params.port in self.fail_ports or self.credentials in self.rejected_credentials:
            raise ConnectionError("broker no disponible")
        self.connected = True

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        if not (self.up and self.connected):
            raise ConnectionError("sin enlace")
        self.in_flight += 1
        self.max_in_flight = max(self.max_in_flight, self.in_flight)
        try:
            await asyncio.sleep(0)  # el PUBACK no es instantáneo: permite medir los mensajes en vuelo
            self.published.append((topic, payload, qos))
        finally:
            self.in_flight -= 1

    async def subscribe(self, topic: str, qos: int = 1) -> None:
        if not (self.up and self.connected):
            raise ConnectionError("sin enlace")
        self.subscriptions.append((topic, qos))

    async def disconnect(self) -> None:
        if self.connected:
            self.connected = False
            if self.on_disconnect:
                self.on_disconnect()

    def drop(self) -> None:
        """Simula la caída del enlace por el lado del broker."""
        self.up = False
        self.connected = False
        if self.on_disconnect:
            self.on_disconnect()

    async def deliver(self, topic: str, payload: bytes) -> None:
        """Entrega un mensaje del broker al agente."""
        if self.on_message:
            result = self.on_message(topic, payload)
            if inspect.isawaitable(result):
                await result
