"""Protocolo de AWS IoT Jobs por MQTT (D-07, SPEC-023 R8, R12): pedir el siguiente trabajo, releer su documento
(URL nueva) e informar el estado. El nodo solo usa tópicos bajo su propio Thing.
"""

from __future__ import annotations

import asyncio
import json
import re
from collections.abc import Callable

from ..publisher import Publisher

DESCRIBE_TIMEOUT_S = 30.0
_JOB_ID = re.compile(r"[a-zA-Z0-9_-]{1,64}")


def job_topics(thing: str) -> tuple[str, ...]:
    """Suscripciones del nodo para Jobs."""
    base = f"$aws/things/{thing}/jobs"
    return (f"{base}/notify-next", f"{base}/start-next/accepted", f"{base}/+/get/accepted")


def valid_job_id(value: object) -> bool:
    return isinstance(value, str) and _JOB_ID.fullmatch(value) is not None


class JobsClient:
    def __init__(self, thing: str, publisher: Publisher, on_execution: Callable[[dict], None]) -> None:
        self.base = f"$aws/things/{thing}/jobs"
        self.publisher = publisher
        self.on_execution = on_execution
        self.describe_timeout_s = DESCRIBE_TIMEOUT_S
        self._waiting: dict[str, asyncio.Future] = {}

    async def start_next(self) -> bool:
        """Pide el trabajo en curso o el siguiente; el documento llega con la URL prefirmada recién generada."""
        return await self.publisher.publish(f"{self.base}/start-next", {})

    async def describe(self, job_id: str) -> dict | None:
        """Documento del trabajo con una URL nueva, o None sin respuesta."""
        future = asyncio.get_running_loop().create_future()
        self._waiting[job_id] = future
        try:
            if not await self.publisher.publish(f"{self.base}/{job_id}/get", {"includeJobDocument": True}):
                return None
            return await asyncio.wait_for(future, self.describe_timeout_s)
        except TimeoutError:
            return None
        finally:
            self._waiting.pop(job_id, None)

    async def update(self, job_id: str, status: str, details: dict[str, str]) -> bool:
        return await self.publisher.publish(
            f"{self.base}/{job_id}/update", {"status": status, "statusDetails": details}
        )

    async def handle(self, topic: str, payload: bytes) -> None:
        if not topic.startswith(self.base + "/"):
            return
        try:
            execution = json.loads(payload).get("execution")
        except (ValueError, UnicodeDecodeError, AttributeError):
            return
        if not isinstance(execution, dict) or not valid_job_id(execution.get("jobId")):
            return
        suffix = topic[len(self.base) + 1 :]
        if suffix == "notify-next":
            await self.start_next()
        elif suffix == "start-next/accepted":
            self.on_execution(execution)
        elif suffix == f"{execution['jobId']}/get/accepted":
            future = self._waiting.get(execution["jobId"])
            if future is not None and not future.done():
                future.set_result(execution.get("jobDocument"))
