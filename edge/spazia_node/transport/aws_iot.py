"""Adaptador del SDK de dispositivos de AWS IoT (MQTT 5, TLS mutuo): única pieza que importa `awsiot` (ADR-0005).

Traduce los *futures* del SDK a asyncio. Cada `connect` crea un cliente nuevo y el SDK no reconecta solo:
la reconexión con espera de 1 a 120 s y jitter la decide `Link` (X-09). [NO VERIFICADO] contra IoT Core real.
"""

from __future__ import annotations

import asyncio
from concurrent.futures import Future
from pathlib import Path

from awscrt import mqtt5
from awsiot import mqtt5_client_builder

from .base import ConnectParams, Transport

CONNECT_TIMEOUT_S = 20


class AwsIotTransport(Transport):
    def __init__(self, cert_path: Path, key_path: Path, ca_path: Path | None = None) -> None:
        self._cert, self._key, self._ca = cert_path, key_path, ca_path
        self._client: mqtt5.Client | None = None
        self._loop: asyncio.AbstractEventLoop | None = None
        self._connected: asyncio.Future[None] | None = None

    def _wrap(self, future: Future) -> asyncio.Future:
        return asyncio.wrap_future(future, loop=self._loop)

    def _resolve(self, error: BaseException | None) -> None:
        # Los callbacks del SDK llegan por otro hilo: se devuelven al bucle de asyncio.
        if self._loop is None or self._connected is None:
            return
        target = self._connected

        def settle() -> None:
            if target.done():
                return
            if error is not None:
                target.set_exception(error)
            else:
                target.set_result(None)

        self._loop.call_soon_threadsafe(settle)

    def _on_publish(self, data: mqtt5.PublishReceivedData) -> None:
        handler = self.on_message
        if handler is None or self._loop is None:
            return
        packet = data.publish_packet
        payload = bytes(packet.payload or b"")

        def deliver() -> None:
            result = handler(packet.topic, payload)
            if asyncio.iscoroutine(result):
                asyncio.ensure_future(result)

        self._loop.call_soon_threadsafe(deliver)

    def _on_disconnection(self, _data: mqtt5.LifecycleDisconnectData) -> None:
        callback = self.on_disconnect
        if callback is not None and self._loop is not None:
            self._loop.call_soon_threadsafe(callback)

    async def connect(self, params: ConnectParams) -> None:
        self._loop = asyncio.get_running_loop()
        self._connected = self._loop.create_future()
        options = {
            "endpoint": params.host,
            "port": params.port,
            "cert_filepath": str(self._cert),
            "pri_key_filepath": str(self._key),
            "client_id": params.client_id,
            "connect_options": mqtt5.ConnectPacket(
                keep_alive_interval_sec=params.keep_alive_s, session_expiry_interval_sec=params.session_expiry_s
            ),
            "session_behavior": (
                mqtt5.ClientSessionBehaviorType.CLEAN
                if params.clean_start
                else mqtt5.ClientSessionBehaviorType.REJOIN_POST_SUCCESS
            ),
            "min_reconnect_delay_ms": 120_000,  # el SDK no debe reconectar por su cuenta
            "max_reconnect_delay_ms": 120_000,
            "on_lifecycle_connection_success": lambda _d: self._resolve(None),
            "on_lifecycle_connection_failure": lambda d: self._resolve(ConnectionError(str(d.exception))),
            "on_lifecycle_disconnection": self._on_disconnection,
            "on_publish_received": self._on_publish,
        }
        if self._ca is not None:
            options["ca_filepath"] = str(self._ca)
        client = mqtt5_client_builder.mtls_from_path(**options)
        self._client = client
        client.start()
        try:
            await asyncio.wait_for(self._connected, CONNECT_TIMEOUT_S)
        except BaseException:
            client.stop()
            self._client = None
            raise

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        if self._client is None:
            raise ConnectionError("sin enlace")
        packet = mqtt5.PublishPacket(topic=topic, payload=payload, qos=mqtt5.QoS(qos))
        await self._wrap(self._client.publish(packet))

    async def subscribe(self, topic: str, qos: int = 1) -> None:
        if self._client is None:
            raise ConnectionError("sin enlace")
        packet = mqtt5.SubscribePacket(subscriptions=[mqtt5.Subscription(topic_filter=topic, qos=mqtt5.QoS(qos))])
        await self._wrap(self._client.subscribe(packet))

    async def disconnect(self) -> None:
        client, self._client = self._client, None
        if client is not None:
            client.stop()
