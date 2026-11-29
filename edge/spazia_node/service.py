"""Servicio del agente en el nodo (D-06 L818, 03 L2135): arma controladores, cola y enlace MQTT; avisa a systemd
(`Type=notify`, `WatchdogSec`) y no conecta hasta tener hora válida (NTP antes de conectar).

Uso: python -m spazia_node.service --config /etc/spazia-node/node.json
"""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import random
import socket
from pathlib import Path

from .agent import Agent
from .capture.wiring import attach as attach_capture
from .certs import CertStore
from .certs import attach as attach_certs
from .config import NodeConfig
from .deploy import attach
from .hal import Controllers, real, simulated
from .hal.base import Clock
from .queue import OutboxQueue
from .shadow import shadow_topic
from .telemetry import StaticHealth, SystemHealth
from .transport import Link, Transport
from .vision.frames import FrameSource, RealFrameSource, SimulatedFrameSource
from .vision.zones_shadow import subscriptions as zone_topics

EXIT_RESTART = 75  # salida no nula: systemd reinicia la unidad (Restart=on-failure) tras `restart_service`
SYNC_WAIT_S = 5.0
STALL_S = 120.0  # sin avance del bucle en este lapso (espera máxima 60 s + plazo del PUBACK 30 s) se deja de avisar


def notify(message: str) -> None:
    """Protocolo sd_notify por el socket de `NOTIFY_SOCKET`; sin systemd no hace nada."""
    address = os.environ.get("NOTIFY_SOCKET")
    if not address or not hasattr(socket, "AF_UNIX"):
        return
    if address.startswith("@"):
        address = "\0" + address[1:]
    with socket.socket(socket.AF_UNIX, socket.SOCK_DGRAM) as sock:
        sock.connect(address)
        sock.sendall(message.encode("utf-8"))


def build_controllers(config: NodeConfig, data_dir: Path, clock: Clock | None = None) -> Controllers:
    """Elige real o simulado por interfaz según el archivo local (D-06); la salud real lee /proc y /sys."""
    pick = config.controllers
    clock = clock or (
        real.SystemClock() if pick["clock"] == "real" else simulated.SimulatedClock(real.SystemClock().now())
    )
    sensor = real.RealEnvironmentSensor() if pick["environment_sensor"] == "real" else None
    return Controllers(
        clock,
        sensor or simulated.SimulatedEnvironmentSensor(clock),
        real.RealDisplay() if pick["display"] == "real" else simulated.SimulatedDisplay(),
        real.RealBuzzer() if pick["buzzer"] == "real" else simulated.SimulatedBuzzer(),
        real.RealCountSource() if pick["count_source"] == "real" else simulated.SimulatedCountSource(),
        SystemHealth(str(data_dir)) if pick["clock"] == "real" else StaticHealth(),
    )


def build_frame_source(config: NodeConfig) -> FrameSource:
    """Cámara real o escena sintética según la fuente de conteo elegida (D-06); ninguna guarda imágenes (INV-07)."""
    return RealFrameSource() if config.controllers["count_source"] == "real" else SimulatedFrameSource()


async def _supervise(agent: Agent, clock: Clock) -> None:
    """Latido a systemd solo si el bucle avanza (`agent.last_tick` cambia); si se atasca, systemd lo reinicia."""
    interval = min(int(os.environ.get("WATCHDOG_USEC", "60000000")) / 2e6, SYNC_WAIT_S)
    seen, still = agent.last_tick, 0.0
    while True:
        if agent.last_tick != seen:  # se compara el cambio, no la diferencia: un salto del reloj no lo confunde
            seen, still = agent.last_tick, 0.0
        if still <= STALL_S:
            notify("WATCHDOG=1")
        await clock.sleep(interval)
        still += interval


async def _connect_when_synced(link: Link, clock: Clock) -> None:
    while not clock.is_synchronized():
        await clock.sleep(SYNC_WAIT_S)
    await link.run()


async def serve(settings: dict, transport: Transport, ctl: Controllers | None = None) -> int:
    """Corre agente, enlace y supervisión hasta un reinicio pedido por orden; devuelve el código de salida."""
    config = NodeConfig.from_dict(settings)
    data_dir = Path(settings.get("state_dir", "/var/lib/spazia-node"))
    data_dir.mkdir(parents=True, exist_ok=True)
    ctl = ctl or build_controllers(config, data_dir)
    thing = settings["thing_name"]
    queue = OutboxQueue(str(data_dir / "queue.sqlite"))
    certs = CertStore(data_dir, thing, transport.credentials)
    transport.credentials = certs.active()  # el último certificado rotado con éxito (SPEC-027 R5)
    link = Link(transport, ctl.clock, random.Random(), settings["endpoint"], thing, env=config.env)
    link.extra_topics = (shadow_topic(thing, "get/accepted"), shadow_topic(thing, "update/delta"), *zone_topics(thing))
    agent = Agent(thing, config, ctl, queue, link, state_dir=data_dir / "state")
    link.handler = agent.handle_message
    attach_capture(agent, link, build_frame_source(config))  # vista instantánea, validación y zonas (SPEC-024)
    deployment = attach(agent, link, data_dir)  # antes de conectar: agrega las suscripciones de Jobs (SPEC-023)
    attach_certs(agent, link, deployment, certs, data_dir)  # rotación de certificado por Job (ADR-0028)
    notify("READY=1")
    background = (_supervise(agent, ctl.clock), _connect_when_synced(link, ctl.clock), deployment.run())
    helpers = [asyncio.ensure_future(c) for c in background]
    try:
        await agent.run()
    finally:
        notify("STOPPING=1")
        await link.stop()
        for task in helpers:
            task.cancel()
        await asyncio.gather(*helpers, return_exceptions=True)
        await deployment.close()  # un trabajo a medias se retoma al arrancar
        agent.commands.close()
        queue.close()
    return EXIT_RESTART if agent.restart_requested else 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="spazia_node.service", description="Agente del nodo de Spazia")
    parser.add_argument("--config", type=Path, default=Path("/etc/spazia-node/node.json"))
    args = parser.parse_args(argv)
    settings = json.loads(args.config.read_text(encoding="utf-8"))
    from .transport.aws_iot import AwsIotTransport  # el SDK solo se carga en el nodo (ADR-0005)

    ca = settings.get("ca")
    transport = AwsIotTransport(Path(settings["cert"]), Path(settings["key"]), Path(ca) if ca else None)
    return asyncio.run(serve(settings, transport))


if __name__ == "__main__":
    raise SystemExit(main())
