"""Verificación de artefactos firmados en el nodo (SPEC-023 R9, INV-12): el nodo solo verifica, nunca firma."""

from .errors import DeployError
from .keys import KEY_ENV, default_key_path, load_public_key
from .manifest import Manifest, parse_manifest, version_tuple
from .verify import VerifiedDocument, verify_document

__all__ = [
    "KEY_ENV",
    "DeployError",
    "Manifest",
    "VerifiedDocument",
    "default_key_path",
    "load_public_key",
    "parse_manifest",
    "verify_document",
    "version_tuple",
]
