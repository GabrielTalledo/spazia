"""Transporte MQTT 3.1.1 sobre WebSocket sin TLS, solo para el emulador contra el *broker* local (SPEC-024 §7.2,
CP-22 local con Mosquitto). El nodo real usa `aws_iot.py` (MQTT 5 con TLS mutuo, ADR-0005).

Implementa lo mínimo que usa `Link`: CONNECT, SUBSCRIBE, PUBLISH con QoS 0 y 1 (con PUBACK), PINGREQ y DISCONNECT.
Usa `aiohttp`, que ya es dependencia del agente: no agrega paquetes.
"""

from __future__ import annotations

import asyncio
import contextlib
import struct

import aiohttp

from .base import ConnectParams, Transport

CONNECT, CONNACK, PUBLISH, PUBACK, SUBSCRIBE, SUBACK = 1, 2, 3, 4, 8, 9
PINGREQ, PINGRESP, DISCONNECT = 12, 13, 14
REPLY_TIMEOUT_S = 10.0


def varint(value: int) -> bytes:
    out = bytearray()
    while True:
        byte, value = value % 128, value // 128
        out.append(byte | (0x80 if value else 0))
        if not value:
            return bytes(out)


def text(value: str) -> bytes:
    raw = value.encode("utf-8")
    return struct.pack("!H", len(raw)) + raw


def packet(kind: int, flags: int, body: bytes) -> bytes:
    return bytes([kind << 4 | flags]) + varint(len(body)) + body


def split_packets(buffer: bytearray) -> list[tuple[int, int, bytes]]:
    """Extrae del búfer los paquetes completos como (tipo, banderas, cuerpo); deja el resto incompleto."""
    found = []
    while len(buffer) >= 2:
        length, multiplier, index = 0, 1, 1
        while True:
            if index >= len(buffer):
                return found
            byte = buffer[index]
            length += (byte & 0x7F) * multiplier
            multiplier *= 128
            index += 1
            if not byte & 0x80:
                break
        if len(buffer) < index + length:
            return found
        found.append((buffer[0] >> 4, buffer[0] & 0x0F, bytes(buffer[index : index + length])))
        del buffer[: index + length]
    return found


def parse_publish(flags: int, body: bytes) -> tuple[str, int, int | None, bytes]:
    """(tópico, QoS, identificador o None, carga) de un PUBLISH recibido."""
    size = struct.unpack("!H", body[:2])[0]
    topic, rest, qos = body[2 : 2 + size].decode("utf-8"), body[2 + size :], (flags >> 1) & 0x03
    if qos:
        return topic, qos, struct.unpack("!H", rest[:2])[0], rest[2:]
    return topic, qos, None, rest


class WebSocketTransport(Transport):
    """Un `ClientSession` por conexión; el `Link` decide cuándo reconectar (igual que con el SDK)."""

    def __init__(self, url: str) -> None:
        self.url = url
        self._session: aiohttp.ClientSession | None = None
        self._ws: aiohttp.ClientWebSocketResponse | None = None
        self._tasks: list[asyncio.Task] = []
        self._waiting: dict[tuple[int, int], asyncio.Future] = {}
        self._next_id = 0

    def _packet_id(self) -> int:
        self._next_id = self._next_id % 65535 + 1
        return self._next_id

    async def _send(self, data: bytes) -> None:
        if self._ws is None or self._ws.closed:
            raise ConnectionError("sin enlace")
        await self._ws.send_bytes(data)

    def _expect(self, kind: int, packet_id: int) -> asyncio.Future:
        future = asyncio.get_running_loop().create_future()
        self._waiting[(kind, packet_id)] = future
        return future

    async def connect(self, params: ConnectParams) -> None:
        await self.disconnect()
        self._session = aiohttp.ClientSession()
        try:
            self._ws = await self._session.ws_connect(self.url, protocols=("mqtt",), autoping=True)
            connack = self._expect(CONNACK, 0)
            self._tasks = [asyncio.ensure_future(self._read())]
            header = text("MQTT") + bytes([4, 0x02]) + struct.pack("!H", params.keep_alive_s)
            await self._send(packet(CONNECT, 0, header + text(params.client_id)))
            code = await asyncio.wait_for(connack, REPLY_TIMEOUT_S)
            if code:
                raise ConnectionError(f"CONNACK rechazado con código {code}")
            self._tasks.append(asyncio.ensure_future(self._ping(params.keep_alive_s)))
        except BaseException:
            await self.disconnect()
            raise

    async def _ping(self, keep_alive_s: int) -> None:
        while True:
            await asyncio.sleep(max(keep_alive_s / 2, 1))
            await self._send(packet(PINGREQ, 0, b""))

    async def _read(self) -> None:
        buffer = bytearray()
        try:
            async for message in self._ws:  # type: ignore[union-attr]
                if message.type != aiohttp.WSMsgType.BINARY:
                    break
                buffer.extend(message.data)
                for kind, flags, body in split_packets(buffer):
                    await self._dispatch(kind, flags, body)
        finally:
            self._closed()

    async def _dispatch(self, kind: int, flags: int, body: bytes) -> None:
        if kind == CONNACK:
            self._settle((CONNACK, 0), body[1])
        elif kind in (PUBACK, SUBACK):
            packet_id = struct.unpack("!H", body[:2])[0]
            self._settle((kind, packet_id), body[2] if kind == SUBACK else 0)
        elif kind == PUBLISH:
            topic, qos, packet_id, payload = parse_publish(flags, body)
            if qos and packet_id is not None:
                await self._send(packet(PUBACK, 0, struct.pack("!H", packet_id)))
            handler = self.on_message
            if handler is not None:
                result = handler(topic, payload)
                if asyncio.iscoroutine(result):
                    asyncio.ensure_future(result)

    def _settle(self, key: tuple[int, int], value: int) -> None:
        future = self._waiting.pop(key, None)
        if future is not None and not future.done():
            future.set_result(value)

    def _closed(self) -> None:
        for future in self._waiting.values():
            if not future.done():
                future.set_exception(ConnectionError("enlace cerrado"))
        self._waiting.clear()
        if self._ws is not None and self.on_disconnect is not None:
            self.on_disconnect()

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        if not qos:
            await self._send(packet(PUBLISH, 0, text(topic) + payload))
            return
        packet_id = self._packet_id()
        acked = self._expect(PUBACK, packet_id)
        await self._send(packet(PUBLISH, 0x02, text(topic) + struct.pack("!H", packet_id) + payload))
        await acked  # el plazo lo pone `Link`; si el enlace cae, lanza ConnectionError

    async def subscribe(self, topic: str, qos: int = 1) -> None:
        packet_id = self._packet_id()
        granted = self._expect(SUBACK, packet_id)
        await self._send(packet(SUBSCRIBE, 0x02, struct.pack("!H", packet_id) + text(topic) + bytes([qos])))
        if await asyncio.wait_for(granted, REPLY_TIMEOUT_S) == 0x80:
            raise ConnectionError(f"suscripción rechazada: {topic}")

    async def disconnect(self) -> None:
        ws, session, tasks = self._ws, self._session, self._tasks
        self._tasks = []
        if ws is not None and not ws.closed:
            with contextlib.suppress(Exception):
                await ws.send_bytes(packet(DISCONNECT, 0, b""))
            await ws.close()
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        self._ws = None  # tras cancelar la lectura: `_closed` ya avisó la caída si el enlace estaba vivo
        if session is not None:
            await session.close()
        self._session = None
