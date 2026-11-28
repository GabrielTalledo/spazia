"""Conmutación, salud y retorno automático (SPEC-023 R10, R11, INV-12): queda la versión nueva sana o la anterior.

`pending` se persiste antes de conmutar: el proceso que arranca tras el reinicio (o la guarda) sabe adónde volver.
"""

from __future__ import annotations

from collections.abc import Awaitable, Callable

from ..signing import DeployError
from .outcome import Outcomes
from .slots import SlotStore
from .state import DeployState

MAX_ATTEMPTS = 3  # arranques con la salud sin resolver antes de volver (un modelo que tumba el proceso)

Health = Callable[[str], Awaitable[bool]]


class Activation:
    def __init__(
        self,
        state: DeployState,
        slots: SlotStore,
        outcomes: Outcomes,
        health: Health,
        restart: Callable[[], None],
    ) -> None:
        self.state = state
        self.slots = slots
        self.outcomes = outcomes
        self.health = health
        self.restart = restart

    def begin(self, job_id: str, kind: str, slot: str, record: dict, about: dict) -> None:
        self.state["pending"] = {
            "job_id": job_id,
            "kind": kind,
            "slot": slot,
            "from_slot": self.slots.current_slot(kind),
            "record": record,
            "about": about,
            "attempts": 0,
            "boots": 0,
            "switched": False,
            "reverted": False,
        }
        self.state.save()
        self._switch()

    def _switch(self) -> None:
        pending = self.state["pending"]
        self.slots.switch(pending["kind"], pending["slot"])
        pending["switched"] = True
        self.state.save()
        self.restart()

    async def resume(self) -> None:
        """Se llama al arrancar el servicio: confirma la versión conmutada o vuelve a la anterior."""
        pending = self.state["pending"]
        if pending is None:
            return
        if pending["reverted"]:  # la guarda de arranque ya volvió atrás
            await self._report_rollback("El servicio no arrancó con la versión nueva; se volvió a la anterior.")
            return
        if not pending["switched"]:  # corte entre guardar y conmutar
            self._switch()
            return
        pending["attempts"] += 1
        self.state.save()
        if pending["attempts"] <= MAX_ATTEMPTS and await self.health(pending["kind"]):
            await self._confirm()
            return
        revert(self.state, self.slots)
        self.restart()
        await self._report_rollback("El servicio no publicó en el plazo; se volvió a la versión anterior.")

    async def _confirm(self) -> None:
        pending, kind = self.state["pending"], self.state["pending"]["kind"]
        record = pending["record"]
        if pending["about"].get("operation") == "rollback_model":
            self.state["previous"][kind] = None  # reversión en un paso; el contador máximo no baja (R11)
        else:
            self.state["previous"][kind] = self.state["active"][kind]
            self.state["highest_counter"][kind] = record["counter"]
        self.state["active"][kind] = record
        self.state["pending"] = None
        await self.outcomes.succeed(pending["job_id"], pending["about"])

    async def _report_rollback(self, detail: str) -> None:
        pending = self.state["pending"]
        self.state["pending"] = None
        await self.outcomes.fail(pending["job_id"], DeployError("rolled_back", detail), pending["about"])


def revert(state: DeployState, slots: SlotStore) -> None:
    """Devuelve `current` a la ranura anterior (sin ella, a la versión de fábrica) y lo deja anotado."""
    pending = state["pending"]
    slots.switch(pending["kind"], pending["from_slot"])
    pending["reverted"] = True
    state.save()
