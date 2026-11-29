"""Interfaz del transporte MQTT 5 (ADR-0005): el agente solo conoce esto; el SDK vive en `aws_iot.py`."""

from __future__ import annotations

from abc import ABC, abstractmethod
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from pathlib import Path

MQTT_PORT = 8883
FALLBACK_PORT = 443
ALPN_MQTT = "x-amzn-mqtt-ca"  # nombre ALPN de IoT Core para MQTT por 443 (D-28, RG-11)


class PublishRejectedError(Exception):
    """El broker respondió el PUBACK con un código de rechazo: el mensaje sigue pendiente en la cola (INV-01)."""

    def __init__(self, reason_code: int) -> None:
        super().__init__(f"PUBACK rechazado con código {reason_code}")
        self.reason_code = reason_code


@dataclass(frozen=True)
class ConnectParams:
    """Parámetros de conexión de R30: sesión persistente 1 h, keep-alive 60 s, clientid = Thing (INV-06)."""

    host: str
    port: int
    alpn: str | None
    client_id: str
    keep_alive_s: int = 60
    session_expiry_s: int = 3600
    clean_start: bool = False


@dataclass(frozen=True)
class Credentials:
    """Certificado X.509 y clave privada del nodo en disco (RG-07): la clave nunca viaja, solo su ruta local."""

    cert_path: Path
    key_path: Path


class Transport(ABC):
    """Cliente MQTT 5 ya autenticado con TLS mutuo; las publicaciones se dan por buenas con el PUBACK (QoS 1).

    `credentials` se lee en cada `connect`: la rotación (SPEC-027 R5) la cambia y prueba una conexión nueva.
    """

    credentials: Credentials | None = None
    on_disconnect: Callable[[], None] | None = None
    on_message: Callable[[str, bytes], Awaitable[None] | None] | None = None

    @abstractmethod
    async def connect(self, params: ConnectParams) -> None:
        """Conecta o lanza una excepción si el broker no responde."""

    @abstractmethod
    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        """Vuelve con un PUBACK de éxito; lanza `PublishRejectedError` si lo rechaza o si el enlace cae."""

    @abstractmethod
    async def subscribe(self, topic: str, qos: int = 1) -> None:
        """Suscribe a un tópico con el QoS pedido."""

    @abstractmethod
    async def disconnect(self) -> None:
        """Cierra el enlace; debe invocar `on_disconnect`."""

    async def reachable(self, params: ConnectParams) -> bool | None:
        """Sondeo barato de la red hacia el broker (sin TLS ni MQTT); None si el transporte no lo ofrece."""
        return None
