"""Prueba de scripts/sign-model.py con un par Ed25519 efímero generado en la propia prueba (SPEC-023 §3)."""

import base64
import contextlib
import importlib.util
import io
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives.serialization import Encoding, NoEncryption, PrivateFormat, PublicFormat

SPEC = importlib.util.spec_from_file_location("sign_model", Path(__file__).with_name("sign-model.py"))
sign_model = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(sign_model)


def public_pem(key: Ed25519PrivateKey) -> bytes:
    return key.public_key().public_bytes(Encoding.PEM, PublicFormat.SubjectPublicKeyInfo)


class SignModelTest(unittest.TestCase):
    def test_signs_exact_bytes_and_rejects_a_foreign_key(self):
        key = Ed25519PrivateKey.generate()
        manifest = b'{"counter":1,"kind":"model","v":1}'
        with tempfile.TemporaryDirectory() as folder, mock.patch.dict(os.environ, {"CI": ""}):
            root = Path(folder)
            (root / "manifest.json").write_bytes(manifest)
            (root / "key.pem").write_bytes(key.private_bytes(Encoding.PEM, PrivateFormat.PKCS8, NoEncryption()))
            (root / "public.pem").write_bytes(public_pem(key))
            (root / "other.pem").write_bytes(public_pem(Ed25519PrivateKey.generate()))
            args = ["--manifest", str(root / "manifest.json"), "--key", str(root / "key.pem"), "--public-key"]
            out, err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                self.assertEqual(sign_model.main(args + [str(root / "public.pem")]), 0)
                self.assertEqual(sign_model.main(args + [str(root / "other.pem")]), 1)
        lines = out.getvalue().split()
        self.assertEqual(len(lines), 1, "una firma que no verifica no se imprime")
        key.public_key().verify(base64.b64decode(lines[0]), manifest)


if __name__ == "__main__":
    unittest.main()
