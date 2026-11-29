"""Rotación del certificado del nodo emulado (SPEC-027 R5-R7, ADR-0028, FE-54, RG-07, INV-06, INV-12): servicio
completo con el broker en memoria y una CA de prueba que firma la CSR. Frontera S: reloj y controladores simulados.
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import os
import stat
from datetime import timedelta
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID
from sim import START, SimulationEnd, StopClock, validators

from spazia_node import service
from spazia_node.certs.store import CertStore
from spazia_node.config import NodeConfig
from spazia_node.transport import Credentials, FakeTransport

THING = "0191f3a2-7c4e-7a10-8b2c-3d4e5f607182"
ROTATION = "0191f3a2-9d00-7b20-9c3d-4e5f60718293"
JOBS = f"$aws/things/{THING}/jobs"
ISSUED = f"tesis-spazia/dev/v1/{THING}/cert/issued"
JOB_AT_S, END = 60, START + timedelta(minutes=12)


def job_document(subject_cn: str = THING) -> dict:
    return {
        "v": 1,
        "operation": "rotate_certificate",
        "rotation_id": ROTATION,
        "key_algorithm": "ec_p256",
        "subject_cn": subject_cn,
    }


class TestCa:
    """Aprovisionador de prueba: firma la CSR como `CreateCertificateFromCsr` (sin ver nunca la clave privada)."""

    __test__ = False

    def __init__(self) -> None:
        self.key = ec.generate_private_key(ec.SECP256R1())
        self.name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Spazia CA de prueba")])

    def issue(self, csr_pem: str, public_key=None) -> dict:
        csr = x509.load_pem_x509_csr(csr_pem.encode("ascii"))
        cert = (
            x509.CertificateBuilder()
            .subject_name(csr.subject)
            .issuer_name(self.name)
            .public_key(public_key or csr.public_key())
            .serial_number(x509.random_serial_number())
            .not_valid_before(START)
            .not_valid_after(START + timedelta(days=365))
            .sign(self.key, hashes.SHA256())
        )
        der = cert.public_bytes(serialization.Encoding.DER)
        return {
            "v": 1,
            "rotation_id": ROTATION,
            "certificate_id": hashlib.sha256(der).hexdigest(),
            "certificate_pem": cert.public_bytes(serialization.Encoding.PEM).decode("ascii"),
            "not_after": "2027-11-29T00:00:00Z",
        }


def new_credentials(tmp_path: Path) -> Credentials:
    root = tmp_path / "certs"
    return Credentials(root / f"{ROTATION}.cert.pem", root / f"{ROTATION}.key.pem")


def run_service(tmp_path: Path, transport: FakeTransport, issue, document: dict | None = None) -> None:
    """Entrega el Job al minuto; cuando sale la CSR, `issue(csr)` responde (o no) con el certificado emitido."""
    clock = StopClock(end=END)
    seen = {"job": False, "csr": False}

    def hook(c: StopClock) -> None:
        if not seen["job"] and transport.connected and (c.now() - START).total_seconds() >= JOB_AT_S:
            seen["job"] = True
            execution = {"execution": {"jobId": "rot-1", "jobDocument": document or job_document()}}
            asyncio.ensure_future(transport.deliver(f"{JOBS}/start-next/accepted", json.dumps(execution).encode()))
        csrs = [json.loads(p) for t, p, _ in transport.published if t.endswith("/csr")]
        if csrs and not seen["csr"]:
            seen["csr"] = True
            for topic, payload in issue(csrs[-1]):
                asyncio.ensure_future(transport.deliver(topic, json.dumps(payload).encode()))

    clock.hook = hook
    settings = {"thing_name": THING, "endpoint": "example-ats.iot", "env": "dev", "state_dir": str(tmp_path)}

    async def go():
        ctl = service.build_controllers(NodeConfig(), tmp_path, clock)
        try:
            await service.serve(settings, transport, ctl)
        except SimulationEnd:
            pass

    asyncio.run(go())


def provisioned_transport(tmp_path: Path) -> FakeTransport:
    transport = FakeTransport()
    transport.credentials = Credentials(tmp_path / "prov" / "cert.pem", tmp_path / "prov" / "key.pem")
    return transport


def job_updates(transport: FakeTransport) -> list[tuple[int, dict]]:
    return [(i, json.loads(p)) for i, (t, p, _) in enumerate(transport.published) if t == f"{JOBS}/rot-1/update"]


def published(transport: FakeTransport, kind: str) -> list[tuple[int, dict]]:
    return [(i, json.loads(p)) for i, (t, p, _) in enumerate(transport.published) if t.endswith("/" + kind)]


def test_r5_rotation_connects_with_the_new_certificate_and_reports_after_the_event(tmp_path):
    ca, transport = TestCa(), provisioned_transport(tmp_path)
    run_service(tmp_path, transport, lambda csr: [(ISSUED, ca.issue(csr["csr_pem"]))])
    updates = job_updates(transport)
    assert [u["status"] for _, u in updates] == ["IN_PROGRESS", "SUCCEEDED"]
    rotated = [(i, e) for i, e in published(transport, "event") if e["code"] == "certificate_rotated"]
    assert len(rotated) == 1 and rotated[0][0] < updates[-1][0]  # el núcleo revoca el anterior solo tras el evento
    assert rotated[0][1]["detail"]["rotation_id"] == ROTATION
    assert transport.credentials == new_credentials(tmp_path)  # al cerrar el servicio el enlace se corta
    check = validators(("event", "cert-csr"))
    assert not list(check["event"].iter_errors(rotated[0][1]))
    ((_, csr),) = published(transport, "csr")
    assert not list(check["cert-csr"].iter_errors(csr))
    subject = x509.load_pem_x509_csr(csr["csr_pem"].encode()).subject
    assert [a.value for a in subject.get_attributes_for_oid(NameOID.COMMON_NAME)] == [THING]
    assert [i for i, _ in published(transport, "readings")][-1] > updates[-1][0]  # sigue publicando
    assert not [p for _, p, _ in transport.published if b"PRIVATE KEY" in p]  # RG-07


def test_r6_failed_connection_returns_to_the_previous_certificate_and_keeps_publishing(tmp_path):
    ca, transport = TestCa(), provisioned_transport(tmp_path)
    provisioned = transport.credentials
    transport.rejected_credentials.add(new_credentials(tmp_path))  # el broker no acepta el certificado nuevo
    run_service(tmp_path, transport, lambda csr: [(ISSUED, ca.issue(csr["csr_pem"]))])
    updates = job_updates(transport)
    assert [(u["status"], u["statusDetails"].get("code")) for _, u in updates][-1] == ("FAILED", "connect_failed")
    assert transport.credentials == provisioned  # al cerrar el servicio el enlace se corta
    assert not [e for _, e in published(transport, "event") if e["code"] == "certificate_rotated"]
    assert not new_credentials(tmp_path).key_path.exists()  # el par pendiente se descarta
    assert [i for i, _ in published(transport, "readings")][-1] > updates[-1][0]  # INV-12
    assert not [p for _, p, _ in transport.published if b"PRIVATE KEY" in p]


def test_a_certificate_for_another_key_or_another_node_topic_is_not_used(tmp_path):
    ca, transport = TestCa(), provisioned_transport(tmp_path)
    foreign = ec.generate_private_key(ec.SECP256R1()).public_key()

    def issue(csr: dict) -> list:
        good = ca.issue(csr["csr_pem"])
        other_node = ISSUED.replace(THING, "0191f3a2-0000-7000-8000-000000000000")
        return [(other_node, good), (ISSUED, ca.issue(csr["csr_pem"], public_key=foreign))]

    run_service(tmp_path, transport, issue)
    updates = job_updates(transport)
    assert [(u["status"], u["statusDetails"].get("code")) for _, u in updates][-1] == ("FAILED", "certificate_mismatch")
    assert transport.credentials == provisioned_transport(tmp_path).credentials


def test_a_job_for_another_subject_is_rejected_without_a_csr(tmp_path):
    from spazia_node.certs.rotation import valid_job

    assert valid_job(job_document()) and not valid_job(job_document() | {"extra": 1})
    assert not list(validators(("cert-rotation-job",))["cert-rotation-job"].iter_errors(job_document()))
    transport = provisioned_transport(tmp_path)
    run_service(tmp_path, transport, lambda csr: [], job_document("0191f3a2-0000-7000-8000-000000000000"))
    assert [(u["status"], u["statusDetails"]["code"]) for _, u in job_updates(transport)] == [
        ("REJECTED", "invalid_document")
    ]
    assert not published(transport, "csr")


def test_the_private_key_is_written_with_owner_only_permissions(tmp_path, monkeypatch):
    """En toda plataforma: el código pide 0600 al crear y al ajustar la clave; en POSIX, además, el modo real."""
    real_open, real_chmod = os.open, os.chmod
    requested: dict[str, list] = {"open": [], "chmod": []}
    key_path = new_credentials(tmp_path).key_path

    def spy_open(path, flags, mode=0o777, *args, **kwargs):
        if Path(path) == key_path:
            requested["open"].append((flags, mode))
        return real_open(path, flags, mode, *args, **kwargs)

    def spy_chmod(path, mode, *args, **kwargs):
        if Path(path) == key_path:
            requested["chmod"].append(mode)
        return real_chmod(path, mode, *args, **kwargs)

    monkeypatch.setattr(os, "open", spy_open)
    monkeypatch.setattr(os, "chmod", spy_chmod)
    ca, transport = TestCa(), provisioned_transport(tmp_path)
    run_service(tmp_path, transport, lambda csr: [(ISSUED, ca.issue(csr["csr_pem"]))])
    assert key_path.is_file()
    assert requested["open"] and all(flags & os.O_CREAT and mode == 0o600 for flags, mode in requested["open"])
    assert requested["chmod"] and all(mode == 0o600 for mode in requested["chmod"])
    if os.name == "posix":
        assert stat.S_IMODE(key_path.stat().st_mode) == 0o600


def test_the_rotation_key_is_saved_in_sec1(tmp_path):
    store = CertStore(tmp_path, THING, None)
    store.csr_pem("r-1")
    header = (store.root / "r-1.key.pem").read_bytes().splitlines()[0]
    assert b"EC PRIVATE" in header  # SEC1; la cabecera de PKCS#8 no nombra el algoritmo
