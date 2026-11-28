"""Descarga por la URL prefirmada que entrega Jobs (SPEC-023 R8, R12): solo HTTPS, con tope de tamaño.

La URL nunca se guarda, se registra ni aparece en un error (SPEC-023 §2.4).
"""

from __future__ import annotations

import hashlib
from pathlib import Path

import aiohttp

DOWNLOAD_TIMEOUT_S = 900
CHUNK = 64 * 1024


class FetchError(Exception):
    """La descarga no terminó (red, URL vencida o inválida): se puede pedir otra URL."""


async def http_fetch(url: str, destination: Path, max_bytes: int) -> None:
    """Escribe como mucho `max_bytes + 1`: un archivo más grande que el firmado se detecta por tamaño."""
    if not url.startswith("https://"):
        raise FetchError("la URL no es HTTPS")
    timeout = aiohttp.ClientTimeout(total=DOWNLOAD_TIMEOUT_S, sock_read=60)
    try:
        async with aiohttp.ClientSession(timeout=timeout, trust_env=True) as session:
            async with session.get(url, allow_redirects=False) as response:
                if response.status != 200:
                    raise FetchError(f"respuesta {response.status}")
                await _write(response, destination, max_bytes)
    except (aiohttp.ClientError, TimeoutError, OSError) as error:
        raise FetchError(type(error).__name__) from None  # sin la causa: su texto incluye la URL


async def _write(response: aiohttp.ClientResponse, destination: Path, max_bytes: int) -> None:
    written = 0
    with destination.open("wb") as handle:
        async for chunk in response.content.iter_chunked(CHUNK):
            handle.write(chunk[: max_bytes + 1 - written])
            written += len(chunk)
            if written > max_bytes:
                return


def matches(path: Path, size_bytes: int, sha256: str) -> bool:
    """Tamaño y SHA-256 del archivo iguales a los firmados (CP-38)."""
    if not path.is_file() or path.stat().st_size != size_bytes:
        return False
    with path.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest() == sha256
