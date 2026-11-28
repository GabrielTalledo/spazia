"""Clave pública de firma instalada en el nodo (ADR-0022, AA-08): archivo del paquete o `SPAZIA_SIGNING_PUBLIC_KEY`.

Sin clave legible no se acepta ningún artefacto (falla cerrada).
"""

from __future__ import annotations

import os
from pathlib import Path

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey

from .errors import DeployError

KEY_ENV = "SPAZIA_SIGNING_PUBLIC_KEY"
KEY_FILE = "model-signing-public.pem"


def default_key_path() -> Path:
    override = os.environ.get(KEY_ENV)
    return Path(override) if override else Path(__file__).with_name(KEY_FILE)


def load_public_key(path: Path | None = None) -> Ed25519PublicKey:
    try:
        key = serialization.load_pem_public_key((path or default_key_path()).read_bytes())
    except (OSError, ValueError) as error:
        raise DeployError("signature_invalid", "No hay una clave pública de firma legible en el nodo.") from error
    if not isinstance(key, Ed25519PublicKey):
        raise DeployError("signature_invalid", "La clave pública instalada no es Ed25519.")
    return key
