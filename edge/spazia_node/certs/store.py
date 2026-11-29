"""Almacén de certificados del nodo (SPEC-027 R5-R6, ADR-0028, RG-07): genera el par EC P-256 en disco con permisos
0600 y arma la CSR; la clave privada nunca sale de este directorio, solo su ruta llega al transporte.
"""

from __future__ import annotations

import json
import os
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

from ..transport import Credentials

CERTS_DIR = "certs"
ACTIVE_FILE = "active.json"


class CertStore:
    """Claves y certificados propios bajo `data_dir/certs`; `active.json` apunta al par vigente (escritura atómica)."""

    def __init__(self, data_dir: Path, node_id: str, provisioned: Credentials | None) -> None:
        self.root = Path(data_dir) / CERTS_DIR
        self.node_id = node_id
        self.provisioned = provisioned  # el par de aprovisionamiento nunca se borra desde aquí

    def _key_path(self, rotation_id: str) -> Path:
        return self.root / f"{rotation_id}.key.pem"

    def _cert_path(self, rotation_id: str) -> Path:
        return self.root / f"{rotation_id}.cert.pem"

    def active(self) -> Credentials | None:
        """Par vigente: el último rotado con éxito o, si no hay, el de aprovisionamiento."""
        try:
            doc = json.loads((self.root / ACTIVE_FILE).read_text(encoding="utf-8"))
            current = Credentials(Path(doc["cert"]), Path(doc["key"]))
        except (OSError, ValueError, KeyError, TypeError):
            return self.provisioned
        return current if current.cert_path.is_file() and current.key_path.is_file() else self.provisioned

    def _private_key(self, rotation_id: str) -> ec.EllipticCurvePrivateKey:
        """Carga la clave de la rotación o la genera (reintento del mismo trabajo: la misma clave)."""
        path = self._key_path(rotation_id)
        if path.is_file():
            key = serialization.load_pem_private_key(path.read_bytes(), password=None)
            if isinstance(key, ec.EllipticCurvePrivateKey):
                return key
        self.root.mkdir(parents=True, exist_ok=True)
        key = ec.generate_private_key(ec.SECP256R1())
        # SEC1 (`EC PRIVATE KEY`): el cliente TLS del SDK no abre una clave EC en PKCS#8 en todos los sistemas.
        pem = key.private_bytes(
            serialization.Encoding.PEM, serialization.PrivateFormat.TraditionalOpenSSL, serialization.NoEncryption()
        )
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "wb") as handle:
            handle.write(pem)
        os.chmod(path, 0o600)
        return key

    def csr_pem(self, rotation_id: str) -> str:
        """CSR PKCS#10 firmada con SHA-256 y CN = node_id (INV-06); solo lleva la clave pública."""
        key = self._private_key(rotation_id)
        name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, self.node_id)])
        csr = x509.CertificateSigningRequestBuilder().subject_name(name).sign(key, hashes.SHA256())
        return csr.public_bytes(serialization.Encoding.PEM).decode("ascii")

    def matches(self, rotation_id: str, cert_pem: str) -> bool:
        """El certificado emitido corresponde a la clave pendiente y a este nodo."""
        path = self._key_path(rotation_id)
        if not path.is_file():
            return False
        try:
            cert = x509.load_pem_x509_certificate(cert_pem.encode("ascii"))
        except ValueError:
            return False
        key = serialization.load_pem_private_key(path.read_bytes(), password=None)
        names = cert.subject.get_attributes_for_oid(NameOID.COMMON_NAME)
        public = serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo
        same_key = cert.public_key().public_bytes(*public) == key.public_key().public_bytes(*public)
        return same_key and [n.value for n in names] == [self.node_id]

    def save_certificate(self, rotation_id: str, cert_pem: str) -> Credentials:
        path = self._cert_path(rotation_id)
        path.write_text(cert_pem, encoding="ascii")
        return Credentials(path, self._key_path(rotation_id))

    def activate(self, credentials: Credentials) -> None:
        """Fija el par nuevo como vigente (reemplazo atómico) y borra los pares propios anteriores."""
        doc = {"cert": str(credentials.cert_path), "key": str(credentials.key_path)}
        tmp = self.root / (ACTIVE_FILE + ".tmp")
        tmp.write_text(json.dumps(doc), encoding="utf-8")
        os.replace(tmp, self.root / ACTIVE_FILE)
        keep = {credentials.cert_path.resolve(), credentials.key_path.resolve()}
        if self.provisioned is not None:
            keep |= {self.provisioned.cert_path.resolve(), self.provisioned.key_path.resolve()}
        for path in self.root.glob("*.pem"):
            if path.resolve() not in keep:
                path.unlink(missing_ok=True)

    def discard(self, rotation_id: str) -> None:
        """Rotación fallida: el par pendiente se borra y el vigente no cambia."""
        self._cert_path(rotation_id).unlink(missing_ok=True)
        self._key_path(rotation_id).unlink(missing_ok=True)
