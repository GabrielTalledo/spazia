"""Sumidero local del emulador (SPEC-006 R35, SPEC-007): escribe en el SQS local el cuerpo que produce la regla de
ingesta, `SELECT *, topic(2) AS node_id, topic(3) AS kind, timestamp() AS received_at`, para correr la cadena sin nube.

Solo existe en el emulador. `sent_at` se reescribe siempre con el reloj real: con destino real, un reloj acelerado haría
que el núcleo marcara `ts_skewed` (03 L579).
"""

from __future__ import annotations

import asyncio
import json
from collections.abc import Awaitable, Callable
from datetime import UTC, datetime
from urllib.parse import urlsplit

from ..envelope import utc_iso
from ..publisher import Publisher
from .emulation import kind_of

Sender = Callable[[str], Awaitable[None]]  # envía un cuerpo ya serializado a la cola


def rule_body(topic: str, payload: dict, received_at_ms: int) -> dict:
    """Cuerpo idéntico al de la regla: el mensaje más `node_id` y `kind` del tópico y `received_at` en milisegundos."""
    parts = topic.split("/")
    return {**payload, "node_id": parts[-2], "kind": kind_of(topic), "received_at": received_at_ms}


def boto_sender(queue_url: str) -> Sender:
    """Cliente de SQS (ElasticMQ en la Compose): el extremo sale de la propia URL de la cola."""
    import boto3  # extra «enroll»; solo hace falta con este sumidero

    parts = urlsplit(queue_url)
    client = boto3.client(
        "sqs",
        endpoint_url=f"{parts.scheme}://{parts.netloc}",
        region_name="us-east-1",
        aws_access_key_id="local",
        aws_secret_access_key="local",
    )

    async def send(body: str) -> None:
        await asyncio.to_thread(client.send_message, QueueUrl=queue_url, MessageBody=body)

    return send


class LocalQueuePublisher(Publisher):
    def __init__(self, sender: Sender, now: Callable[[], datetime] | None = None) -> None:
        self._sender = sender
        self._now = now or (lambda: datetime.now(UTC))

    async def publish(self, topic: str, payload: dict) -> bool:
        moment = self._now()
        stamped = {**payload, "sent_at": utc_iso(moment)}
        body = rule_body(topic, stamped, int(moment.timestamp() * 1000))
        try:
            await self._sender(json.dumps(body, ensure_ascii=False))
        except Exception:  # cola caída: sin acuse, el mensaje sigue en la cola local del nodo (INV-01)
            return False
        return True
