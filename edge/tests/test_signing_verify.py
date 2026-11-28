"""Verificación del manifiesto firmado (SPEC-023 R9, §3 PV-14; INV-12): claves efímeras y ejemplos del contrato."""

from __future__ import annotations

import base64
import json

import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.rsa import generate_private_key
from sim import contract_examples, validators

from spazia_node import __version__
from spazia_node.deploy.pv14_kit import Signer, job_document, manifest_for, model_bundle
from spazia_node.signing import (
    KEY_ENV,
    DeployError,
    default_key_path,
    load_public_key,
    parse_manifest,
    verify_document,
    version_tuple,
)
from spazia_node.signing.verify import NodeIdentity

NODE = NodeIdentity("dev", "00000000-0000-4000-8000-000000000001", __version__)
CONTENT = model_bundle("1.0.0")
HIGHEST = {"model": 4, "agent": 0}


@pytest.fixture
def signer(tmp_path):
    signer = Signer()
    signer.key = load_public_key(signer.write_public(tmp_path / "public.pem"))
    return signer


def manifest(**changes) -> dict:
    return manifest_for(CONTENT, "1.0.0", 5, "env:dev") | changes


def rejected(signer, document, highest=HIGHEST) -> str:
    with pytest.raises(DeployError) as caught:
        verify_document(document, signer.key, NODE, highest)
    assert caught.value.status == "REJECTED"
    return caught.value.code


def test_valid_document_is_accepted_for_env_and_node_targets(signer):
    for target in ("env:dev", f"node:{NODE.node_id}"):
        verified = verify_document(job_document(signer, manifest(target=target)), signer.key, NODE, HIGHEST)
        assert (verified.manifest.counter, verified.manifest.target) == (5, target)


def test_document_of_the_kit_follows_the_job_document_contract(signer):
    marker = next(doc for name, doc, _ in contract_examples("job-document") if name == "deploy-model.json")
    document = job_document(signer, manifest())
    document["artifact"]["url"] = marker["artifact"]["url"]
    validators(("job-document",))["job-document"].validate(document)


def test_signature_of_another_key_is_rejected(signer):
    assert rejected(signer, job_document(Signer(), manifest())) == "signature_invalid"


def test_altered_manifest_bytes_break_the_signature(signer):
    document = job_document(signer, manifest())
    raw = base64.b64decode(document["artifact"]["manifest"])
    document["artifact"]["manifest"] = base64.b64encode(raw.replace(b'"counter":5', b'"counter":9')).decode()
    assert rejected(signer, document) == "signature_invalid"


@pytest.mark.parametrize("missing", ["manifest", "signature"])
def test_document_without_signed_manifest_is_rejected(signer, missing):
    document = job_document(signer, manifest())
    del document["artifact"][missing]
    assert rejected(signer, document) == "unsigned_manifest"
    assert rejected(signer, {"v": 1, "operation": "deploy_model"}) == "unsigned_manifest"


@pytest.mark.parametrize(
    ("field", "value", "code"),
    [
        ("kind", "agent", "kind_mismatch"),
        ("target", "env:prod", "target_mismatch"),
        ("sha256", "0" * 64, "hash_mismatch"),
        ("size_bytes", 1, "hash_mismatch"),
        ("counter", 99, "counter_not_monotonic"),
        ("name", "otro", "signature_invalid"),
        ("version", "9.9.9", "signature_invalid"),
        ("min_agent_version", "0.0.1", "signature_invalid"),
    ],
)
def test_every_document_field_must_match_the_signed_manifest(signer, field, value, code):
    document = job_document(signer, manifest())
    document["artifact"][field] = value
    assert rejected(signer, document) == code


@pytest.mark.parametrize("counter", [3, 4])
def test_replay_and_older_counter_are_rejected(signer, counter):
    assert rejected(signer, job_document(signer, manifest(counter=counter))) == "counter_not_monotonic"


def test_rollback_is_not_limited_by_the_counter(signer):
    document = job_document(signer, manifest(counter=1), "rollback_model")
    assert verify_document(document, signer.key, NODE, HIGHEST).operation == "rollback_model"


def test_kind_target_and_agent_version_are_checked(signer):
    assert rejected(signer, job_document(signer, manifest(), "update_agent")) == "kind_mismatch"
    assert rejected(signer, job_document(signer, manifest(), "format_disk")) == "kind_mismatch"
    assert rejected(signer, job_document(signer, manifest(target="env:prod"))) == "target_mismatch"
    other = manifest(target="node:00000000-0000-4000-8000-000000000002")
    assert rejected(signer, job_document(signer, other)) == "target_mismatch"
    assert rejected(signer, job_document(signer, manifest(min_agent_version="99.0.0"))) == "agent_too_old"


def test_validly_signed_manifest_outside_the_schema_is_rejected(signer):
    assert rejected(signer, job_document(signer, manifest(extra="x"))) == "signature_invalid"
    assert rejected(signer, job_document(signer, manifest(format="agent_bundle"))) == "signature_invalid"


def test_parser_agrees_with_the_manifest_contract_examples():
    for name, document, valid in contract_examples("model-manifest"):
        raw = json.dumps(document).encode()
        if valid:
            assert parse_manifest(raw).counter == document["counter"], name
        else:
            with pytest.raises(DeployError):
                parse_manifest(raw)


def test_repeated_keys_are_rejected():
    raw = json.dumps(manifest())[:-1] + ',"counter":6}'
    with pytest.raises(DeployError):
        parse_manifest(raw.encode())


def test_semver_precedence():
    ordered = ["0.9.9", "1.0.0-alpha", "1.0.0-alpha.2", "1.0.0-alpha.10", "1.0.0", "1.0.1", "1.10.0"]
    assert sorted(ordered, key=version_tuple) == ordered


def test_public_key_path_is_configurable_and_fails_closed(tmp_path, monkeypatch):
    path = Signer().write_public(tmp_path / "otra.pem")
    monkeypatch.setenv(KEY_ENV, str(path))
    assert default_key_path() == path
    assert load_public_key() is not None
    monkeypatch.delenv(KEY_ENV)
    assert default_key_path().parent.name == "signing"
    with pytest.raises(DeployError, match="clave pública"):
        load_public_key(tmp_path / "no-existe.pem")


def test_a_key_of_another_algorithm_is_not_accepted(tmp_path):
    public = generate_private_key(public_exponent=65537, key_size=2048).public_key()
    path = tmp_path / "rsa.pem"
    path.write_bytes(public.public_bytes(serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo))
    with pytest.raises(DeployError, match="Ed25519"):
        load_public_key(path)
