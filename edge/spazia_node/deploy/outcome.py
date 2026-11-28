"""Resultado de un trabajo (SPEC-023 R9, R10): `statusDetails` para Jobs y evento `deploy_failed` de `event.v1`.

El resultado se persiste antes de informarlo: si no hay enlace se repite después sin volver a ejecutar.
"""

from __future__ import annotations

import re
from collections.abc import Awaitable, Callable

from ..signing import DeployError
from .state import DeployState

_OPERATIONS = ("deploy_model", "rollback_model", "update_agent")
_PATTERNS = {"name": r"[a-z0-9_-]{1,40}", "version": r"[0-9]+\.[0-9]+\.[0-9]+([-+][0-9A-Za-z.-]+)?"}

Report = Callable[[str, str, dict], Awaitable[bool]]


def subject(doc: object) -> dict:
    """Operación, nombre, versión y contador del documento, solo si cumplen `event.v1`."""
    if not isinstance(doc, dict):
        return {}
    artifact = doc.get("artifact") if isinstance(doc.get("artifact"), dict) else {}
    result: dict = {}
    if doc.get("operation") in _OPERATIONS:
        result["operation"] = doc["operation"]
    for key, pattern in _PATTERNS.items():
        if isinstance(artifact.get(key), str) and re.fullmatch(pattern, artifact[key]):
            result[key] = artifact[key]
    counter = artifact.get("counter")
    if isinstance(counter, int) and not isinstance(counter, bool) and counter >= 1:
        result["counter"] = counter
    return result


class Outcomes:
    def __init__(self, state: DeployState, report: Report, emit_event: Callable[[str, dict], None]) -> None:
        self.state = state
        self.report = report
        self.emit_event = emit_event

    async def succeed(self, job_id: str, about: dict) -> None:
        await self._close(job_id, "SUCCEEDED", "ok", about)

    async def fail(self, job_id: str, error: DeployError, about: dict) -> None:
        self.emit_event("deploy_failed", {**about, "code": error.code, "detail": error.detail})
        await self._close(job_id, error.status, error.code, about)

    async def _close(self, job_id: str, status: str, code: str, about: dict) -> None:
        details = {"code": code}
        for key in ("version", "counter"):
            if key in about:
                details[key] = str(about[key])[:64]
        self.state["last_job"] = {"job_id": job_id, "status": status, "details": details, "reported": False}
        self.state.save()
        await self.flush()

    async def flush(self) -> None:
        """Informa a Jobs el último resultado que aún no salió."""
        last = self.state["last_job"]
        if last and not last["reported"] and await self.report(last["job_id"], last["status"], last["details"]):
            last["reported"] = True
            self.state.save()

    async def repeat(self, job_id: str) -> bool:
        """Un trabajo ya cerrado que vuelve a llegar recibe el mismo resultado, sin ejecutarse otra vez."""
        last = self.state["last_job"]
        if not last or last["job_id"] != job_id:
            return False
        last["reported"] = False
        await self.flush()
        return True
