"""Une el motor de despliegue con el agente y su enlace (SPEC-023, D-07): rutas, suscripciones y bucle propio.

Uso en el servicio, antes de conectar: `deployment = attach(agent, link, data_dir)` y `deployment.run()` como tarea.
"""

from __future__ import annotations

import asyncio
from collections.abc import Awaitable, Callable
from pathlib import Path

from .. import __version__
from ..signing.verify import NodeIdentity
from .engine import DeployEngine, Fetcher, Ports
from .fetch import http_fetch
from .health import HEALTH_TIMEOUT_S, AgentHealth
from .jobs import JobsClient, job_topics
from .state import ARTIFACTS_DIR

POLL_S = 5.0
IDLE_REQUEST_S = 300.0  # un aviso perdido (sesión MQTT vencida) se recupera pidiendo el siguiente trabajo


class Deployment:
    def __init__(self, agent, link, data_dir: Path, *, key_path: Path | None, fetch: Fetcher, health_timeout_s: float):
        self.agent = agent
        self.link = link
        self.jobs = JobsClient(agent.node_id, link, self._on_execution)
        ports = Ports(
            report=self.jobs.update,
            refresh=self.jobs.describe,
            emit_event=agent.emit_event,
            health=AgentHealth(agent, health_timeout_s),
            restart=self._restart,
            fetch=fetch,
            key_path=key_path,
        )
        node = NodeIdentity(agent.config.env, agent.node_id, __version__)
        self.engine = DeployEngine(Path(data_dir) / ARTIFACTS_DIR, node, ports)
        self._tasks: set[asyncio.Task] = set()
        # Otras operaciones de Jobs sin artefacto firmado (rotación de certificado, ADR-0028) y su informe pendiente.
        self.operations: dict[str, Callable[[str, dict], Awaitable[None]]] = {}
        self.flushers: list[Callable[[], Awaitable[None]]] = []

    async def close(self) -> None:
        """Cancela los trabajos en curso al detener el servicio; lo pendiente se retoma al arrancar."""
        for task in self._tasks:
            task.cancel()
        await asyncio.gather(*self._tasks, return_exceptions=True)

    def _restart(self) -> None:
        self.agent.restart_requested = True  # el bucle termina y systemd levanta el servicio (EXIT_RESTART)

    def _on_execution(self, execution: dict) -> None:
        """En tarea aparte: la entrega MQTT no se bloquea y puede llegar la respuesta de una URL nueva."""
        if self.agent.restart_requested:
            return
        document = execution.get("jobDocument")
        operation = document.get("operation") if isinstance(document, dict) else None
        handler = self.operations.get(operation, self.engine.process)
        task = asyncio.ensure_future(handler(execution["jobId"], document))
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def drain(self) -> None:
        while self._tasks:
            await asyncio.gather(*self._tasks)

    async def run(self) -> None:
        """Con hora válida resuelve lo pendiente; luego informa resultados y pide trabajos al (re)conectar."""
        clock = self.agent.ctl.clock
        while not clock.is_synchronized():
            await clock.sleep(POLL_S)
        await self.engine.resume()
        was_connected, idle = False, 0.0
        while not self.agent.restart_requested:
            connected = bool(getattr(self.link, "connected", True))
            if connected:
                await self.engine.outcomes.flush()
                for flush in self.flushers:
                    await flush()
                if (not was_connected or idle >= IDLE_REQUEST_S) and not self.engine.busy:
                    idle = 0.0 if await self.jobs.start_next() else idle
            was_connected = connected
            await clock.sleep(POLL_S)
            idle += POLL_S
            await asyncio.sleep(0)


def attach(
    agent,
    link,
    data_dir: Path,
    *,
    key_path: Path | None = None,
    fetch: Fetcher = http_fetch,
    health_timeout_s: float = HEALTH_TIMEOUT_S,
) -> Deployment:
    """Registra rutas y suscripciones de Jobs, y entrega al agente la versión del modelo y el bloqueo de órdenes."""
    deployment = Deployment(agent, link, data_dir, key_path=key_path, fetch=fetch, health_timeout_s=health_timeout_s)
    agent.register_job_routes(deployment.jobs.handle)
    agent.deployed_model = deployment.engine.model_version
    agent.commands.updating = lambda: deployment.engine.busy  # D-07: al actualizar, solo órdenes de pantalla
    link.extra_topics = (*getattr(link, "extra_topics", ()), *job_topics(agent.node_id))
    return deployment
