"""Transporte MQTT 5 del agente (ADR-0005): interfaz, enlace con reconexión y doble de pruebas."""

from .base import ALPN_MQTT, FALLBACK_PORT, MQTT_PORT, ConnectParams, Transport
from .fake import FakeTransport
from .link import Link, commands_topic

__all__ = [
    "ALPN_MQTT",
    "FALLBACK_PORT",
    "MQTT_PORT",
    "ConnectParams",
    "FakeTransport",
    "Link",
    "Transport",
    "commands_topic",
]
