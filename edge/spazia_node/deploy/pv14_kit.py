"""Piezas del escenario PV-14 y de las pruebas (SPEC-023 §3): artefactos mínimos, firma con claves efímeras y un
servicio de Jobs en memoria. Solo las carga el escenario; el agente del nodo no las usa ni firma nada.
"""

from __future__ import annotations

import asyncio
import base64
import hashlib
import io
import json
import tarfile
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from .fetch import FetchError

BROKEN_WEIGHTS = b"BROKEN"  # el contador del escenario no puede cargar un modelo con estos pesos
ISSUED_AT = "2026-01-05T11:00:00Z"


def bundle(files: dict[str, bytes]) -> bytes:
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w") as archive:
        for name, content in files.items():
            info = tarfile.TarInfo(name)
            info.size = len(content)
            archive.addfile(info, io.BytesIO(content))
    return buffer.getvalue()


def model_bundle(version: str, broken: bool = False) -> bytes:
    weights = BROKEN_WEIGHTS if broken else f"pesos {version}".encode()
    return bundle({"people.param": b"7767517\n1 1\n", "people.bin": weights})


def agent_bundle(version: str) -> bytes:
    init = f'__version__ = "{version}"\n'.encode()
    return bundle({"spazia_node/__init__.py": init, "spazia_node/service.py": b"READY = True\n"})


class Signer:
    """Par Ed25519 efímero: la clave privada vive solo en memoria durante la corrida."""

    def __init__(self) -> None:
        self._private = Ed25519PrivateKey.generate()

    def write_public(self, path: Path) -> Path:
        public = self._private.public_key()
        encoding, layout = serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo
        path.write_bytes(public.public_bytes(encoding, layout))
        return path

    def sign(self, manifest: dict) -> tuple[str, str]:
        """(manifiesto en base64, firma en base64) sobre el JSON canónico sin salto final."""
        raw = json.dumps(manifest, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()
        return base64.b64encode(raw).decode(), base64.b64encode(self._private.sign(raw)).decode()


def manifest_for(content: bytes, version: str, counter: int, target: str, kind: str = "model") -> dict:
    manifest = {
        "v": 1,
        "kind": kind,
        "name": "people" if kind == "model" else "spazia-node",
        "version": version,
        "format": "ncnn" if kind == "model" else "agent_bundle",
        "size_bytes": len(content),
        "sha256": hashlib.sha256(content).hexdigest(),
        "min_agent_version": "0.1.0",
        "target": target,
        "counter": counter,
        "issued_at": ISSUED_AT,
    }
    if kind == "model":
        manifest["source_weights_sha256"] = hashlib.sha256(b"pesos de origen").hexdigest()
    return manifest


def job_document(signer: Signer, manifest: dict, operation: str = "deploy_model") -> dict:
    encoded, signature = signer.sign(manifest)
    copied = ("kind", "name", "version", "size_bytes", "sha256", "min_agent_version", "format", "target", "counter")
    artifact = {key: manifest[key] for key in copied}
    artifact |= {"manifest": encoded, "signature": signature, "url": "https://artifacts.invalid/pendiente"}
    return {"v": 1, "operation": operation, "artifact": artifact}


class MemoryJobs:
    """Jobs en memoria con la forma de los tópicos de AWS IoT; hace de enlace y de descarga con URL que vencen."""

    def __init__(self, thing: str, deliver) -> None:
        self.base = f"$aws/things/{thing}/jobs"
        self.deliver = deliver
        self.connected = True
        self.extra_topics: tuple[str, ...] = ()
        self.jobs: dict[str, dict] = {}
        self.downloads = 0
        self._urls: dict[str, bytes | None] = {}
        self._tasks: set[asyncio.Task] = set()

    def add(self, job_id: str, document: dict, content: bytes, expired_urls: int = 0) -> None:
        job = {"document": document, "content": content, "expired": expired_urls, "status": "QUEUED", "details": {}}
        self.jobs[job_id] = job
        self._send("notify-next", {"execution": {"jobId": job_id}})

    def _execution(self, job_id: str) -> dict:
        """Cada lectura genera una URL nueva; las primeras `expired` ya nacen vencidas."""
        job = self.jobs[job_id]
        url = f"https://artifacts.invalid/{job_id}/{len(self._urls) + 1}"
        self._urls[url] = None if job["expired"] > 0 else job["content"]
        job["expired"] -= 1
        document = {**job["document"], "artifact": {**job["document"]["artifact"], "url": url}}
        return {"execution": {"jobId": job_id, "status": job["status"], "jobDocument": document}}

    def _next(self) -> str | None:
        return next((k for k, j in self.jobs.items() if j["status"] in ("QUEUED", "IN_PROGRESS")), None)

    def _send(self, suffix: str, body: dict) -> None:
        task = asyncio.ensure_future(self.deliver(f"{self.base}/{suffix}", json.dumps(body).encode()))
        self._tasks.add(task)

    async def publish(self, topic: str, payload: dict) -> bool:
        if not self.connected or not topic.startswith(self.base + "/"):
            return False
        parts = topic[len(self.base) + 1 :].split("/")
        if parts == ["start-next"]:
            job_id = self._next()
            if job_id:
                self.jobs[job_id]["status"] = "IN_PROGRESS"
                self._send("start-next/accepted", self._execution(job_id))
        elif parts[1:] == ["get"]:
            self._send(f"{parts[0]}/get/accepted", self._execution(parts[0]))
        elif parts[1:] == ["update"]:
            self.jobs[parts[0]].update(status=payload["status"], details=payload["statusDetails"])
        return True

    async def fetch(self, url: str, destination: Path, max_bytes: int) -> None:
        self.downloads += 1
        content = self._urls.get(url)
        if content is None:
            raise FetchError("URL vencida")
        destination.write_bytes(content[: max_bytes + 1])

    async def settle(self, deployment) -> None:
        """Espera las entregas y los trabajos en curso."""
        while self._tasks or deployment._tasks:
            pending = [*self._tasks, *deployment._tasks]
            await asyncio.gather(*pending)
            self._tasks.difference_update(pending)
            await asyncio.sleep(0)
