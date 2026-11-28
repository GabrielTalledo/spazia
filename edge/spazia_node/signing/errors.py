"""Falla de un despliegue (SPEC-023 R9, R10): código de `event.v1` y detalle en español, sin URL ni trazas."""

from __future__ import annotations

# Rechazos de verificación: la ejecución del Job queda REJECTED; los demás códigos la dejan FAILED.
REJECTION_CODES = frozenset(
    {
        "unsigned_manifest",
        "signature_invalid",
        "hash_mismatch",
        "counter_not_monotonic",
        "kind_mismatch",
        "target_mismatch",
        "agent_too_old",
        "rollback_not_previous",
    }
)


class DeployError(Exception):
    def __init__(self, code: str, detail: str) -> None:
        super().__init__(detail)
        self.code = code
        self.detail = detail[:200]

    @property
    def status(self) -> str:
        return "REJECTED" if self.code in REJECTION_CODES else "FAILED"
