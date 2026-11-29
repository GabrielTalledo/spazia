"""Adaptador del SDK de dispositivos de AWS IoT (MQTT 5, TLS mutuo): única pieza que importa `awsiot` (ADR-0005).

Traduce los *futures* del SDK a asyncio. Cada `connect` crea un cliente nuevo y el SDK no reconecta solo:
la reconexión con espera de 1 a 120 s y jitter la decide `Link` (X-09), que sondea la red con `reachable`.
[NO VERIFICADO] el sondeo contra IoT Core real.
"""

from __future__ import annotations

import asyncio
from collections.abc import Callable
from concurrent.futures import Future
from pathlib import Path

from awscrt import mqtt5
from awsiot import mqtt5_client_builder

from .base import ConnectParams, Credentials, PublishRejectedError, Transport

CONNECT_TIMEOUT_S = 20
PROBE_TIMEOUT_S = 5.0
ACCEPTED_PUBACK = (0, 16)  # éxito y «sin suscriptores» (MQTT 5); otro código deja el mensaje pendiente


class AwsIotTransport(Transport):
    """Un cliente del SDK por conexión; al reconectar se detiene el anterior y sus callbacks tardíos se ignoran."""

    def __init__(self, cert_path: Path, key_path: Path, ca_path: Path | None = None) -> None:
        self.credentials = Credentials(cert_path, key_path)  # la rotación la sustituye (SPEC-027 R5)
        self._ca = ca_path
        self._client: mqtt5.Client | None = None
        self._loop: asyncio.AbstractEventLoop | None = None
        self._gen: object | None = None  # identidad del cliente vigente; los callbacks de otro se descartan
        self._in_flight: set[asyncio.Future] = set()  # PUBACK pendientes: un cliente detenido no los entrega nunca
        self._aborted: set[asyncio.Future] = set()

    def _wrap(self, future: Future) -> asyncio.Future:
        return asyncio.wrap_future(future, loop=self._loop)

    def _later(self, gen: object, action: Callable[[], object]) -> None:
        # Los callbacks del SDK llegan por otro hilo: vuelven al bucle y se descartan si su cliente ya no es el vigente.
        loop = self._loop
        if loop is None or self._gen is not gen:
            return

        def run() -> None:
            if self._gen is gen:
                action()

        loop.call_soon_threadsafe(run)

    def _resolve(self, gen: object, target: asyncio.Future, error: BaseException | None) -> None:
        def settle() -> None:
            if target.done():
                return
            if error is not None:
                target.set_exception(error)
            else:
                target.set_result(None)

        self._later(gen, settle)

    def _on_publish(self, gen: object, data: mqtt5.PublishReceivedData) -> None:
        handler = self.on_message
        if handler is None:
            return
        packet = data.publish_packet
        payload = bytes(packet.payload or b"")

        def deliver() -> None:
            result = handler(packet.topic, payload)
            if asyncio.iscoroutine(result):
                asyncio.ensure_future(result)

        self._later(gen, deliver)

    def _on_disconnection(self, gen: object) -> None:
        self._later(gen, self._abort_in_flight)
        callback = self.on_disconnect
        if callback is not None:
            self._later(gen, callback)

    def _abort_in_flight(self) -> None:
        """Libera las publicaciones en vuelo al caer el enlace: esperar su plazo retenía el vaciado de la cola."""
        for pending in self._in_flight:
            if not pending.done():
                self._aborted.add(pending)
                pending.cancel()

    async def connect(self, params: ConnectParams) -> None:
        await self.disconnect()  # nunca dos clientes vivos con el mismo clientid
        self._loop = asyncio.get_running_loop()
        connected: asyncio.Future[None] = self._loop.create_future()
        gen = self._gen = object()
        options = {
            "endpoint": params.host,
            "port": params.port,
            "cert_filepath": str(self.credentials.cert_path),
            "pri_key_filepath": str(self.credentials.key_path),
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
            "on_lifecycle_connection_success": lambda _d: self._resolve(gen, connected, None),
            "on_lifecycle_connection_failure": lambda d: self._resolve(
                gen, connected, ConnectionError(str(d.exception))
            ),
            "on_lifecycle_disconnection": lambda _d: self._on_disconnection(gen),
            "on_publish_received": lambda d: self._on_publish(gen, d),
        }
        if self._ca is not None:
            options["ca_filepath"] = str(self._ca)
        client = mqtt5_client_builder.mtls_from_path(**options)
        self._client = client
        client.start()
        try:
            await asyncio.wait_for(connected, CONNECT_TIMEOUT_S)
        except BaseException:
            await self.disconnect()
            raise

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        if self._client is None:
            raise ConnectionError("sin enlace")
        packet = mqtt5.PublishPacket(topic=topic, payload=payload, qos=mqtt5.QoS(qos))
        pending = self._wrap(self._client.publish(packet))
        self._in_flight.add(pending)
        try:
            result = await pending
        except asyncio.CancelledError:
            if pending not in self._aborted:
                raise
            raise ConnectionError("enlace caído con la publicación en vuelo") from None
        finally:
            self._in_flight.discard(pending)
            self._aborted.discard(pending)
        puback = getattr(result, "puback", None)
        code = int(getattr(puback, "reason_code", 0) or 0) if puback is not None else 0
        if code not in ACCEPTED_PUBACK:
            raise PublishRejectedError(code)

    async def subscribe(self, topic: str, qos: int = 1) -> None:
        if self._client is None:
            raise ConnectionError("sin enlace")
        packet = mqtt5.SubscribePacket(subscriptions=[mqtt5.Subscription(topic_filter=topic, qos=mqtt5.QoS(qos))])
        await self._wrap(self._client.subscribe(packet))

    async def reachable(self, params: ConnectParams) -> bool:
        """Abre y cierra un socket TCP al broker: indica si volvió la red, sin gastar un CONNECT de MQTT."""
        try:
            _, writer = await asyncio.wait_for(asyncio.open_connection(params.host, params.port), PROBE_TIMEOUT_S)
        except (OSError, TimeoutError):
            return False
        writer.close()
        return True

    async def disconnect(self) -> None:
        self._abort_in_flight()
        client, self._client, self._gen = self._client, None, None
        if client is not None:
            client.stop()
