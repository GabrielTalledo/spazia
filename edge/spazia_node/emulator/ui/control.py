"""Control de la flota de la interfaz (02 §8.4, LOTE-F1-08 decisiones 1 y 3): crea, acelera y perturba la flota viva.

Corre en el bucle de eventos del servidor; cada nodo avanza minuto a minuto con el reloj a la velocidad elegida.
"""

from __future__ import annotations

import asyncio
import base64
import contextlib
import sys
from collections.abc import Callable
from dataclasses import replace

from ..faults import KINDS, FaultPlan, FaultSpec
from ..fleet import MAX_NODES, FleetSettings, build_fleet
from ..node import EmulatedNode
from ..scenarios import SCENARIOS

DEFAULT_SPEED = 60.0  # la interfaz arranca acelerada para que los cambios se vean en segundos
MIN_SPEED, MAX_SPEED = 1.0, 60.0


class ControlError(ValueError):
    """Pedido no válido; el mensaje, en español claro, llega a la persona."""


class FleetController:
    def __init__(self, settings: FleetSettings) -> None:
        self.settings = settings
        self.plan = FaultPlan()
        self.nodes: list[EmulatedNode] = []
        self.scenario = settings.scenario
        self.speed = settings.speed or (1.0 if settings.sink == "local-queue" else DEFAULT_SPEED)
        self.broadcast: Callable[[dict], None] = lambda _message: None
        self._tasks: list[asyncio.Task] = []
        self._failed: set[int] = set()

    async def create(self, nodes: object, scenario: str | None, seed: object) -> None:
        if isinstance(nodes, bool) or not isinstance(nodes, int) or not 1 <= nodes <= MAX_NODES:
            raise ControlError(
                f"la flota admite de 1 a {MAX_NODES} nodos; para más use el generador de carga sin interfaz"
            )
        scenario = scenario or self.scenario
        if scenario not in SCENARIOS:
            raise ControlError(f"escenario desconocido «{scenario}»; válidos: {', '.join(SCENARIOS)}")
        if seed is not None and (isinstance(seed, bool) or not isinstance(seed, int)):
            raise ControlError("la semilla debe ser un número entero")
        await self.stop()
        self.plan = FaultPlan()
        self.scenario = scenario
        self._failed.clear()
        config = replace(
            self.settings, nodes=nodes, scenario=scenario, seed=seed if seed is not None else self.settings.seed,
            speed=self.speed, faults=[],
        )  # fmt: skip
        try:
            self.nodes = build_fleet(config, self.plan)
        except ValueError as exc:
            raise ControlError(str(exc)) from exc
        for node in self.nodes:
            node.publisher.on_link_change = lambda up, n=node.number: self.broadcast(self.state_message(n, up))
            self._tasks.append(asyncio.create_task(self._loop(node)))

    async def _loop(self, node: EmulatedNode) -> None:
        try:
            while True:
                await node.step()
        except asyncio.CancelledError:
            raise
        except Exception as exc:  # un nodo con error no detiene a los demás
            self._failed.add(node.number)
            print(f"error: el nodo {node.number} se detuvo: {exc}", file=sys.stderr)
        finally:
            node.close()

    async def stop(self) -> None:
        for task in self._tasks:
            task.cancel()
        for task in self._tasks:
            with contextlib.suppress(asyncio.CancelledError):
                await task
        self._tasks.clear()
        self.nodes = []

    def set_speed(self, factor: object) -> None:
        if self.settings.sink == "local-queue":
            raise ControlError("con la cola local el reloj corre siempre a 1×")
        if isinstance(factor, bool) or not isinstance(factor, int | float) or not MIN_SPEED <= factor <= MAX_SPEED:
            raise ControlError("la velocidad debe estar entre 1× y 60×")
        self.speed = float(factor)
        for node in self.nodes:
            node.raw_clock.speed = self.speed

    def set_scenario(self, name: object) -> None:
        if not isinstance(name, str) or name not in SCENARIOS:
            raise ControlError(f"escenario desconocido; válidos: {', '.join(SCENARIOS)}")
        self.scenario = name
        for node in self.nodes:
            node.scenario.set(name)

    def inject(self, body: dict) -> None:
        kind = body.get("kind")
        if kind not in KINDS:
            raise ControlError(f"falla desconocida; válidas: {', '.join(KINDS)}")
        number = body.get("node")
        if number is not None and (isinstance(number, bool) or not isinstance(number, int)):
            raise ControlError("el nodo debe ser un número")
        if number is not None and not 1 <= number <= len(self.nodes):
            raise ControlError("el nodo elegido no está en la flota")
        start_s, duration_s = body.get("start_s", 0), body.get("duration_s", 60)
        numbers = (start_s, duration_s)
        if (
            any(isinstance(v, bool) or not isinstance(v, int | float) for v in numbers)
            or start_s < 0
            or duration_s <= 0
        ):
            raise ControlError("el inicio y la duración deben ser segundos válidos")
        extra = {k: float(body[k]) for k in ("rate", "offset_s") if isinstance(body.get(k), int | float)}
        for node in self.nodes:
            if number in (None, node.number):  # el inicio cuenta desde ahora, en el reloj del emulador
                begin = node.elapsed_minutes() + start_s / 60
                self.plan.add(FaultSpec(kind, node.number, begin, duration_s / 60, **extra))
                node.sync_link()

    def fleet(self) -> list[dict]:
        return [
            {"node": n.number, "alias": f"Nodo {n.number}", "state": "connected" if n.link_up else "disconnected"}
            for n in self.nodes
        ]

    def state_message(self, number: int, up: bool) -> dict:
        return {"type": "state", "node": number, "state": "connected" if up else "disconnected"}

    def frames(self) -> list[dict]:
        """Trama de pantalla por nodo, con el texto y el zumbador para quien no ve el dibujo."""
        return [
            {
                "type": "display", "node": n.number, "width": n.display.width, "height": n.display.height,
                "frame": base64.b64encode(n.display.frame).decode("ascii"), "lines": n.display.lines,
                "style": n.display.style,
                "beeps": n.buzzer.beeps, "failed": n.number in self._failed,
            }
            for n in self.nodes
        ]  # fmt: skip

    def tick(self) -> None:
        for node in self.nodes:
            node.sync_link()
