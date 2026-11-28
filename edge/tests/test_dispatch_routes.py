"""Punto de extensión del despacho: rutas por sufijo de tópico y compatibilidad de `topic_for`."""

import asyncio

from spazia_node.agent import topic_for
from spazia_node.dispatch import DispatchMixin


class _Stub(DispatchMixin):
    node_id = "n1"


def test_topic_for_keeps_format():
    assert topic_for("dev", "n1", "ack") == "$aws/rules/tesis_spazia_dev_ingest/v1/n1/ack"


def test_registered_route_receives_matching_topic_only():
    stub, seen = _Stub(), []

    async def handler(topic: str, payload: bytes) -> None:
        seen.append((topic, payload))

    stub.register_route("/jobs", handler)
    asyncio.run(stub.handle_message("x/n1/jobs", b"a"))
    asyncio.run(stub.handle_message("x/n1/other", b"b"))
    assert seen == [("x/n1/jobs", b"a")]
