"""Firma local, fuera de línea, del manifiesto de un modelo o del agente (SPEC-023 §2.1 I, ADR-0022).

Uso: python scripts/sign-model.py --manifest <archivo> --key <clave privada PEM>
Imprime la firma Ed25519 en base64 de los bytes exactos del archivo y la verifica antes con la clave pública del repositorio.
No se ejecuta en la integración continua ni lee claves de la nube.
"""

import argparse
import base64
import getpass
import os
import sys
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey
from cryptography.hazmat.primitives.serialization import load_pem_private_key, load_pem_public_key

REPOSITORY_PUBLIC_KEY = Path(__file__).resolve().parent.parent / "infra" / "keys" / "model-signing-public.pem"


class SigningError(Exception):
    """Falla con un mensaje apto para la persona; nunca incluye material de la clave."""


def load_private_key(path: Path) -> Ed25519PrivateKey:
    data = path.read_bytes()
    try:
        key = load_pem_private_key(data, password=None)
    except TypeError:
        key = load_pem_private_key(data, password=getpass.getpass("Contraseña de la clave: ").encode())
    if not isinstance(key, Ed25519PrivateKey):
        raise SigningError("La clave privada no es Ed25519.")
    return key


def sign(manifest: bytes, private_key: Ed25519PrivateKey, public_key: Ed25519PublicKey) -> str:
    signature = private_key.sign(manifest)
    try:
        public_key.verify(signature, manifest)
    except InvalidSignature:
        raise SigningError("La clave privada no corresponde a la clave pública del repositorio.") from None
    return base64.b64encode(signature).decode("ascii")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Firma un manifiesto de modelo o de agente.")
    parser.add_argument("--manifest", required=True, type=Path, help="bytes exactos descargados de la plataforma")
    parser.add_argument("--key", required=True, type=Path, help="clave privada Ed25519 en PEM, guardada fuera del repositorio")
    parser.add_argument("--public-key", type=Path, default=REPOSITORY_PUBLIC_KEY, help="clave pública con la que se comprueba")
    args = parser.parse_args(argv)
    if os.environ.get("CI"):
        print("La firma no se ejecuta en la integración continua.", file=sys.stderr)
        return 2
    try:
        public_key = load_pem_public_key(args.public_key.read_bytes())
        if not isinstance(public_key, Ed25519PublicKey):
            raise SigningError("La clave pública no es Ed25519.")
        print(sign(args.manifest.read_bytes(), load_private_key(args.key), public_key))
    except (OSError, ValueError, SigningError) as error:
        print(f"No se pudo firmar: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
