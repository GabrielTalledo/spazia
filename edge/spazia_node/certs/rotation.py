"""Rotación del certificado del nodo por Job `cert-rotation-job.v1` (SPEC-027 R5-R7, ADR-0028, FE-54): CSR con la
clave generada en el nodo, prueba de conexión con el certificado emitido y vuelta al anterior si falla (INV-12).
El Job solo termina SUCCEEDED después de que `certificate_rotated` salió con el certificado nuevo.
"""

from __future__ import annotations

import json
import re
from collections.abc import Awaitable, Callable
from pathlib import Path

from ..envelope import utc_iso
from .store import CertStore

CONNECT_TIMEOUT_S = 60.0  # plazo para conectar con el certificado nuevo antes de volver al anterior
STATE_FILE = "rotation.json"
_JOB_KEYS = {"v", "operation", "rotation_id", "key_algorithm", "subject_cn"}
_ISSUED_KEYS = {"v", "rotation_id", "certificate_id", "certificate_pem", "not_after"}
_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
_CERT_ID = re.compile(r"^[0-9a-f]{64}$")
_CERT_PEM = re.compile(r"^-----BEGIN CERTIFICATE-----\r?\n[A-Za-z0-9+/=\r\n]+-----END CERTIFICATE-----\r?\n?$")

Report = Callable[[str, str, dict[str, str]], Awaitable[bool]]


def valid_job(doc: object) -> bool:
    """Forma de cert-rotation-job.v1 (propiedades cerradas)."""
    return (
        isinstance(doc, dict)
        and set(doc) == _JOB_KEYS
        and doc["v"] == 1
        and doc["operation"] == "rotate_certificate"
        and doc["key_algorithm"] == "ec_p256"
        and isinstance(doc["rotation_id"], str)
        and _UUID.match(doc["rotation_id"]) is not None
    )


def valid_issued(doc: object) -> bool:
    """Forma de cert-issued.v1: solo material público (RG-07)."""
    return (
        isinstance(doc, dict)
        and set(doc) == _ISSUED_KEYS
        and doc["v"] == 1
        and isinstance(doc["certificate_id"], str)
        and _CERT_ID.match(doc["certificate_id"]) is not None
        and isinstance(doc["certificate_pem"], str)
        and len(doc["certificate_pem"]) <= 4096
        and _CERT_PEM.match(doc["certificate_pem"]) is not None
        and "PRIVATE KEY" not in doc["certificate_pem"]
    )


class CertRotation:
    """Una rotación a la vez; su paso se guarda en `rotation.json` para retomarla tras un reinicio."""

    def __init__(self, agent, link, store: CertStore, report: Report, data_dir: Path, timeout_s: float) -> None:
        self.agent, self.link, self.store, self.report = agent, link, store, report
        self.timeout_s = timeout_s
        self._state_path = Path(data_dir) / STATE_FILE
        self.issued_topic = f"tesis-spazia/{agent.config.env}/v1/{agent.node_id}/cert/issued"

    def _load(self) -> dict:
        try:
            return json.loads(self._state_path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return {}

    def _save(self, state: dict) -> None:
        self._state_path.parent.mkdir(parents=True, exist_ok=True)
        self._state_path.write_text(json.dumps(state), encoding="utf-8")

    async def on_job(self, job_id: str, doc: dict) -> None:
        """Paso 2 de ADR-0028: genera o reutiliza la clave de la rotación y publica la CSR (`cert-csr.v1`)."""
        if not valid_job(doc) or doc["subject_cn"] != self.agent.node_id:
            await self.report(job_id, "REJECTED", {"code": "invalid_document"})
            return
        rotation_id = doc["rotation_id"]
        body = {"rotation_id": rotation_id, "csr_pem": self.store.csr_pem(rotation_id)}
        if await self.agent.emit_urgent("csr", body, "on_demand") is None:
            return  # sin hora válida no se publica; el Job vuelve con el siguiente `start-next`
        self._save({"job_id": job_id, "rotation_id": rotation_id, "step": "csr_sent"})
        await self.report(job_id, "IN_PROGRESS", {"step": "csr_sent"})

    async def on_issued(self, topic: str, payload: bytes) -> None:
        """Pasos 4 y 5: prueba el certificado emitido; si conecta queda vigente, si no vuelve al anterior."""
        state = self._load()
        if topic != self.issued_topic or state.get("step") != "csr_sent":
            return
        try:
            doc = json.loads(payload)
        except (ValueError, UnicodeDecodeError):
            return
        if not valid_issued(doc) or doc["rotation_id"] != state["rotation_id"]:
            return
        rotation_id = state["rotation_id"]
        if not self.store.matches(rotation_id, doc["certificate_pem"]):
            await self._fail(state, "certificate_mismatch")
            return
        credentials = self.store.save_certificate(rotation_id, doc["certificate_pem"])
        if not await self.link.try_credentials(credentials, self.timeout_s):
            await self._fail(state, "connect_failed")
            return
        self.store.activate(credentials)
        detail = {"rotation_id": rotation_id, "certificate_id": doc["certificate_id"]}
        event = {"code": "certificate_rotated", "ts": utc_iso(self.agent.ctl.clock.now()), "detail": detail}
        msg_id = await self.agent.emit_urgent("event", event, "on_change")
        self._save(state | {"step": "connected", "event_msg_id": msg_id, "certificate_id": doc["certificate_id"]})
        await self.flush()

    async def _fail(self, state: dict, code: str) -> None:
        """El par pendiente se descarta y el nodo sigue con el vigente (R6, INV-12)."""
        self.store.discard(state["rotation_id"])
        self._save(state | {"step": "failed", "code": code})
        await self.flush()

    async def flush(self) -> None:
        """Informa el final del Job: SUCCEEDED solo con `certificate_rotated` ya confirmado por el broker."""
        state = self._load()
        step = state.get("step")
        if step == "connected" and not self.agent.is_pending(state.get("event_msg_id") or ""):
            if await self.report(state["job_id"], "SUCCEEDED", {"certificate_id": state["certificate_id"]}):
                self._save({})
        elif step == "failed" and await self.report(state["job_id"], "FAILED", {"code": state["code"]}):
            self._save({})
