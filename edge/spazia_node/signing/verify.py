"""Verificación del documento de un Job antes de descargar (SPEC-023 R9): firma, campos, tipo, destino, contador y
versión mínima del agente. El SHA-256 del archivo se comprueba tras la descarga (`deploy.engine`).
"""

from __future__ import annotations

import base64
import binascii
from dataclasses import dataclass

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey

from .errors import DeployError
from .manifest import Manifest, parse_manifest, version_tuple

KIND_BY_OPERATION = {"deploy_model": "model", "rollback_model": "model", "update_agent": "agent"}
MAX_MANIFEST_B64 = 4096
# Campo del documento que no coincide con el firmado -> código del rechazo.
_FIELD_CODES = {
    "kind": "kind_mismatch",
    "target": "target_mismatch",
    "sha256": "hash_mismatch",
    "size_bytes": "hash_mismatch",
    "counter": "counter_not_monotonic",
    "name": "signature_invalid",
    "version": "signature_invalid",
    "format": "signature_invalid",
    "min_agent_version": "signature_invalid",
}


@dataclass(frozen=True)
class VerifiedDocument:
    operation: str
    manifest: Manifest
    manifest_b64: str
    signature: str
    url: str


@dataclass(frozen=True)
class NodeIdentity:
    env: str
    node_id: str
    agent_version: str


def _decode(value: object, what: str) -> bytes:
    try:
        return base64.b64decode(str(value), validate=True)
    except (binascii.Error, ValueError) as error:
        raise DeployError("signature_invalid", f"{what} no está en base64.") from error


def check_signature(public_key: Ed25519PublicKey, manifest_b64: str, signature_b64: str) -> bytes:
    """Bytes exactos del manifiesto si la firma Ed25519 verifica sobre ellos."""
    if len(manifest_b64) > MAX_MANIFEST_B64:
        raise DeployError("signature_invalid", "El manifiesto supera el tamaño permitido.")
    raw = _decode(manifest_b64, "El manifiesto")
    try:
        public_key.verify(_decode(signature_b64, "La firma"), raw)
    except InvalidSignature as error:
        raise DeployError("signature_invalid", "La firma del manifiesto no verifica con la clave instalada.") from error
    return raw


def _signed_parts(doc: object) -> tuple[str, dict, str, str]:
    artifact = doc.get("artifact") if isinstance(doc, dict) else None
    operation = doc.get("operation") if isinstance(doc, dict) else None
    if not isinstance(artifact, dict):
        raise DeployError("unsigned_manifest", "El documento del trabajo no trae un artefacto.")
    manifest, signature = artifact.get("manifest"), artifact.get("signature")
    if not isinstance(manifest, str) or not manifest or not isinstance(signature, str) or not signature:
        raise DeployError("unsigned_manifest", "El documento no trae el manifiesto firmado.")
    if operation not in KIND_BY_OPERATION or doc.get("v") != 1:
        raise DeployError("kind_mismatch", "La operación o la versión del documento no se reconocen.")
    return operation, artifact, manifest, signature


def _check_fields(artifact: dict, manifest: Manifest) -> None:
    for name, code in _FIELD_CODES.items():
        declared, signed = artifact.get(name), getattr(manifest, name)
        if type(declared) is not type(signed) or declared != signed:
            raise DeployError(code, f"El campo {name} del documento no coincide con el manifiesto firmado.")


def _check_scope(operation: str, manifest: Manifest, node: NodeIdentity, highest: dict[str, int]) -> None:
    if manifest.kind != KIND_BY_OPERATION[operation]:
        raise DeployError("kind_mismatch", "El tipo del manifiesto no corresponde a la operación.")
    if manifest.target not in (f"env:{node.env}", f"node:{node.node_id}"):
        raise DeployError("target_mismatch", "El destino firmado no es este entorno ni este nodo.")
    # La reversión vuelve a una versión ya aplicada: se limita a `previous` en el motor (R11), no por contador.
    if operation != "rollback_model" and manifest.counter <= highest.get(manifest.kind, 0):
        raise DeployError("counter_not_monotonic", "El contador no supera al último aplicado.")
    if version_tuple(node.agent_version) < version_tuple(manifest.min_agent_version):
        raise DeployError("agent_too_old", "El agente es anterior a la versión mínima que pide el artefacto.")


def verify_document(
    doc: object, public_key: Ed25519PublicKey, node: NodeIdentity, highest: dict[str, int]
) -> VerifiedDocument:
    operation, artifact, manifest_b64, signature = _signed_parts(doc)
    manifest = parse_manifest(check_signature(public_key, manifest_b64, signature))
    _check_fields(artifact, manifest)
    _check_scope(operation, manifest, node, highest)
    url = artifact.get("url")
    return VerifiedDocument(operation, manifest, manifest_b64, signature, url if isinstance(url, str) else "")
