"""Certificados del nodo: almacén local y rotación por Job (SPEC-027 R5-R7, ADR-0028, FE-54, RG-07)."""

from __future__ import annotations

from pathlib import Path

from .rotation import CONNECT_TIMEOUT_S, CertRotation
from .store import CertStore

__all__ = ["CertRotation", "CertStore", "attach"]


def attach(agent, link, deployment, store: CertStore, data_dir: Path, *, timeout_s: float = CONNECT_TIMEOUT_S):
    """Registra la operación `rotate_certificate` en los Jobs, la ruta `cert/issued` y su suscripción."""
    rotation = CertRotation(agent, link, store, deployment.jobs.update, data_dir, timeout_s)
    deployment.operations["rotate_certificate"] = rotation.on_job
    deployment.flushers.append(rotation.flush)
    agent.register_route("/cert/issued", rotation.on_issued)
    link.extra_topics = (*getattr(link, "extra_topics", ()), rotation.issued_topic)
    return rotation
