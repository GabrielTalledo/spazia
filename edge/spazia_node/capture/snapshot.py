"""Vista instantánea e imagen de configuración en el nodo (SPEC-024 R3, R5, R8; D-27; INV-07; FE-103, FE-66).

Orden → comprobar que el conteo está operativo → capturar → censurar → JPEG con calidad descendente hasta ≤ 100 KB →
publicar en `tesis-spazia/{env}/v1/{node_id}/snapshots/{command_id}` con QoS 0 y sin retención → descartar.
Ante cualquier falla publica `snapshot-error` v1 en el mismo tópico y nunca envía imagen.
"""

from __future__ import annotations

import json
from collections.abc import Awaitable, Callable
from dataclasses import dataclass

from ..commands import CommandError
from ..vision.detection import boxes_to_censor
from ..vision.frames import FrameSource, FrameSourceError
from ..vision.params import VisionConfigError, VisionParams, parse_vision
from . import jpeg
from .censor import MAX_WIDTH_PX, CensorError, censor

MAX_BYTES = 102_400
REPLY_QOS = 0  # command.v1 `reply_qos` y AsyncAPI snapshotResponse: QoS 0, sin retención
MIN_QUALITY = 30  # piso de vision-config v1 `snapshot.jpeg_quality`
QUALITY_STEP = 10
ERRORS = {
    "not_operational": "El conteo del nodo no está operativo",
    "censor_failed": "No se pudo censurar la imagen; no se envió",
    "camera_unavailable": "La cámara no está disponible",
    "too_large": "La imagen censurada no cabe en 100 KB",
}

ReplySink = Callable[[str, bytes, int], Awaitable[bool]]


def snapshot_topic(env: str, node_id: str, command_id: str) -> str:
    return f"tesis-spazia/{env}/v1/{node_id}/snapshots/{command_id}"


def qualities(start: int) -> list[int]:
    """Calidades a probar: la configurada y luego de 10 en 10 hasta el piso de 30."""
    start = max(min(start, 85), MIN_QUALITY)
    steps = list(range(start, MIN_QUALITY, -QUALITY_STEP))
    return steps + [MIN_QUALITY] if not steps or steps[-1] != MIN_QUALITY else steps


def encode_within(width: int, height: int, rgb: bytearray, quality: int, limit: int = MAX_BYTES) -> bytes | None:
    """Primer JPEG ≤ `limit` bajando la calidad; None si ni el piso cabe (`too_large`)."""
    for q in qualities(quality):
        body = jpeg.encode(width, height, rgb, q)
        if len(body) <= limit:
            return body
    return None


@dataclass
class SnapshotService:
    env: str
    node_id: str
    source: FrameSource
    vision: Callable[[], object]  # bloque `vision` vigente de node-config/2
    counting_ready: Callable[[], bool]  # fuente de conteo del agente disponible
    reply: ReplySink
    max_bytes: int = MAX_BYTES

    def params(self) -> VisionParams | None:
        try:
            return parse_vision(self.vision())
        except VisionConfigError:
            return None

    def operational(self) -> bool:
        """`vision_operational` (R5): visión habilitada y válida, con fuente de conteo y cámara disponibles."""
        params = self.params()
        return bool(params and params.enabled and self.counting_ready() and self.source.available())

    async def _fail(self, command_id: str, code: str) -> None:
        body = json.dumps({"v": 1, "command_id": command_id, "error": code}, separators=(",", ":")).encode()
        await self.reply(snapshot_topic(self.env, self.node_id, command_id), body, REPLY_QOS)
        raise CommandError(code, ERRORS[code])

    def _render(self, params: VisionParams, max_width: int) -> bytes | str:
        """JPEG censurado o el código de error; la imagen solo existe en variables locales de esta llamada."""
        try:
            seen = self.source.capture()
        except FrameSourceError:
            return "camera_unavailable"
        if seen.frame is None:
            return "camera_unavailable"
        boxes = boxes_to_censor(seen.detections) if seen.detections is not None else None
        try:
            clean = censor(seen.frame, boxes, max_width, params.snapshot.blur_sigma, params.snapshot.box_padding_px)
        except CensorError:
            return "censor_failed"
        body = encode_within(clean.width, clean.height, clean.pixels, params.snapshot.jpeg_quality, self.max_bytes)
        return body if body is not None else "too_large"

    async def run(self, command_id: str, params_in: dict) -> str:
        """Atiende `capture_snapshot` o `capture_config_image`; devuelve el detalle del acuse (sin la imagen)."""
        params = self.params()
        if params is None or not self.operational():
            await self._fail(command_id, "not_operational")
        max_width = min(int(params_in.get("max_width_px", MAX_WIDTH_PX)), MAX_WIDTH_PX)
        result = self._render(params, max_width)
        if isinstance(result, str):
            await self._fail(command_id, result)
        width, _ = jpeg.dimensions(result)
        size = len(result)
        sent = await self.reply(snapshot_topic(self.env, self.node_id, command_id), result, REPLY_QOS)
        del result
        if not sent:
            raise CommandError("link_down", "No se pudo enviar la imagen")
        return f"Imagen censurada enviada: {size} B, {width} px de ancho"
