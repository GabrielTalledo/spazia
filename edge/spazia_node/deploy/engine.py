"""Motor del despliegue en el nodo (SPEC-023 R9-R12, R18): verifica, descarga en la ranura inactiva, prueba y
conmuta; `rollback_model` vuelve a `previous` sin descargar. Un trabajo a la vez.
"""

from __future__ import annotations

import asyncio
import os
import shutil
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from pathlib import Path

from ..signing import DeployError, VerifiedDocument, load_public_key, verify_document
from ..signing.keys import KEY_ENV, KEY_FILE
from ..signing.verify import KIND_BY_OPERATION, NodeIdentity
from .activation import Activation, Health
from .fetch import FetchError, http_fetch, matches
from .outcome import Outcomes, Report, subject
from .slots import SlotStore
from .smoke import extract, smoke_test
from .state import DeployState

URL_RENEWALS = 3  # R12: documentos nuevos que se piden antes de `download_failed`

Fetcher = Callable[[str, Path, int], Awaitable[None]]
Refresh = Callable[[str], Awaitable[dict | None]]


@dataclass
class Ports:
    """Lo que el motor necesita del agente y del enlace; el emulador y las pruebas inyectan sus dobles."""

    report: Report
    refresh: Refresh
    emit_event: Callable[[str, dict], None]
    health: Health
    restart: Callable[[], None]
    fetch: Fetcher = http_fetch
    key_path: Path | None = None


class DeployEngine:
    def __init__(self, root: Path, node: NodeIdentity, ports: Ports) -> None:
        self.node = node
        self.ports = ports
        self.state = DeployState(root)
        self.slots = SlotStore(root)
        self.outcomes = Outcomes(self.state, ports.report, ports.emit_event)
        self.activation = Activation(self.state, self.slots, self.outcomes, ports.health, ports.restart)
        self._lock = asyncio.Lock()

    @property
    def busy(self) -> bool:
        return self._lock.locked() or self.state["pending"] is not None

    def model_version(self) -> str | None:
        """`nombre@x.y.z` del modelo conmutado o activo, sin sufijo (patrón de `heartbeat.v1`); None: el de fábrica."""
        pending = self.state["pending"]
        switched = pending and pending["kind"] == "model" and pending["switched"] and not pending["reverted"]
        record = pending["record"] if switched else self.state["active"]["model"]
        if not record:
            return None
        return f"{record['name']}@{record['version'].split('+')[0].split('-')[0]}"

    async def resume(self) -> None:
        async with self._lock:
            await self.activation.resume()

    async def process(self, job_id: str, doc: object) -> None:
        async with self._lock:
            pending = self.state["pending"]
            if pending is not None:  # espera la salud tras el reinicio; Jobs vuelve a ofrecer lo demás después
                return
            if await self.outcomes.repeat(job_id):
                return
            about = subject(doc)
            try:
                await self._run(job_id, doc, about)
            except DeployError as error:
                await self.outcomes.fail(job_id, error, about)
            except Exception:  # disco lleno u otra falla local: el trabajo no queda sin respuesta
                error = DeployError("smoke_failed", "No se pudo instalar el artefacto en el nodo.")
                await self.outcomes.fail(job_id, error, about)

    def _verify(self, doc: object) -> VerifiedDocument:
        if self.state.corrupt:
            raise DeployError("counter_not_monotonic", "El estado local de despliegue está ilegible.")
        key = load_public_key(self.ports.key_path)
        return verify_document(doc, key, self.node, self.state["highest_counter"])

    async def _run(self, job_id: str, doc: object, about: dict) -> None:
        verified = self._verify(doc)
        manifest = verified.manifest
        kind = KIND_BY_OPERATION[verified.operation]
        record = {
            "manifest_b64": verified.manifest_b64,
            "signature": verified.signature,
            "name": manifest.name,
            "version": manifest.version,
            "counter": manifest.counter,
        }
        if verified.operation == "rollback_model":
            record = self._previous(kind, verified)
            slot = record["slot"]
            self._restore(kind, slot, verified)
        else:
            slot = self.slots.inactive_slot(kind)
            await self._download(job_id, kind, slot, verified)
            self._install(kind, slot, verified)
        await asyncio.to_thread(smoke_test, kind, self.slots.slot_dir(kind, slot), manifest.version)
        if kind == "agent":
            self._keeps_trust_anchor(self.slots.slot_dir(kind, slot))
        self.activation.begin(job_id, kind, slot, {**record, "slot": slot}, about)

    def _keeps_trust_anchor(self, directory: Path) -> None:
        """Con la clave dentro del paquete, una versión sin ella dejaría al nodo sin poder actualizarse más."""
        configured = self.ports.key_path is not None or os.environ.get(KEY_ENV)
        if not configured and not (directory / "spazia_node" / "signing" / KEY_FILE).is_file():
            raise DeployError("smoke_failed", "La versión nueva del agente quedaría sin la clave pública de firma.")

    def _previous(self, kind: str, verified: VerifiedDocument) -> dict:
        previous = self.state["previous"][kind]
        if not previous or previous["manifest_b64"] != verified.manifest_b64:
            raise DeployError("rollback_not_previous", "El manifiesto no es el de la versión anterior del nodo.")
        return previous

    def _restore(self, kind: str, slot: str, verified: VerifiedDocument) -> None:
        """La versión anterior se vuelve a extraer de su paquete verificado: no se confía en la carpeta."""
        manifest = verified.manifest
        if not matches(self.slots.archive(kind, slot), manifest.size_bytes, manifest.sha256):
            raise DeployError("hash_mismatch", "El paquete guardado de la versión anterior no coincide.")
        extract(self.slots.archive(kind, slot), self.slots.clear(kind, slot))

    def _install(self, kind: str, slot: str, verified: VerifiedDocument) -> None:
        download = self.slots.kind_dir(kind) / "download.part"
        self.state["previous"][kind] = None  # la ranura inactiva se va a sobrescribir
        self.state.save()
        target = self.slots.clear(kind, slot)
        shutil.move(download, self.slots.archive(kind, slot))
        extract(self.slots.archive(kind, slot), target)

    async def _download(self, job_id: str, kind: str, slot: str, verified: VerifiedDocument) -> None:
        manifest, url = verified.manifest, verified.url
        part = self.slots.kind_dir(kind) / "download.part"
        for renewal in range(URL_RENEWALS + 1):
            if renewal:
                url = await self._renewed_url(job_id, verified, url)
            part.unlink(missing_ok=True)
            try:
                await self.ports.fetch(url, part, manifest.size_bytes)
            except FetchError:
                continue
            if matches(part, manifest.size_bytes, manifest.sha256):
                return
            part.unlink(missing_ok=True)
            raise DeployError("hash_mismatch", "El archivo descargado no coincide con el SHA-256 firmado.")
        part.unlink(missing_ok=True)
        raise DeployError("download_failed", "No se pudo descargar el artefacto tras pedir nuevas direcciones.")

    async def _renewed_url(self, job_id: str, verified: VerifiedDocument, url: str) -> str:
        """URL del documento releído; solo se usa si el manifiesto y la firma son los ya verificados."""
        doc = await self.ports.refresh(job_id)
        artifact = doc.get("artifact") if isinstance(doc, dict) else None
        if not isinstance(artifact, dict):
            return url
        if (artifact.get("manifest"), artifact.get("signature")) != (verified.manifest_b64, verified.signature):
            raise DeployError("signature_invalid", "El documento releído cambió el manifiesto firmado.")
        return str(artifact.get("url", url))
