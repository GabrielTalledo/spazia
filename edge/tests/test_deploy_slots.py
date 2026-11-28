"""Ranuras, estado local, prueba de humo y descarga (SPEC-023 §2.1 G, R10; D-07, INV-12)."""

from __future__ import annotations

import asyncio
import io
import tarfile

import pytest

from spazia_node.deploy.fetch import FetchError, http_fetch, matches
from spazia_node.deploy.pv14_kit import agent_bundle, bundle, model_bundle
from spazia_node.deploy.slots import SlotStore
from spazia_node.deploy.smoke import extract, smoke_test
from spazia_node.deploy.state import DeployState
from spazia_node.signing import DeployError


def unpack(tmp_path, content: bytes):
    archive, target = tmp_path / "a.tar", tmp_path / "slot"
    archive.write_bytes(content)
    target.mkdir()
    extract(archive, target)
    return target


def test_current_alternates_between_two_version_directories(tmp_path):
    slots = SlotStore(tmp_path)
    assert slots.current_dir("model") is None
    first = slots.inactive_slot("model")
    slots.clear("model", first)
    slots.switch("model", first)
    second = slots.inactive_slot("model")
    assert second != first and slots.current_slot("model") == first
    slots.clear("model", second)
    slots.switch("model", second)
    assert slots.current_slot("model") == second and slots.inactive_slot("model") == first
    with pytest.raises(ValueError):
        slots.clear("model", second)  # la vigente no se borra
    slots.switch("model", None)
    assert slots.current_dir("model") is None


def test_state_survives_restart_and_a_damaged_file_is_flagged(tmp_path):
    state = DeployState(tmp_path)
    state["highest_counter"]["model"] = 7
    state.save()
    assert DeployState(tmp_path)["highest_counter"]["model"] == 7
    assert not list(tmp_path.glob("*.tmp"))
    state.path.write_text("{", encoding="utf-8")
    assert DeployState(tmp_path).corrupt


def test_model_smoke_accepts_ncnn_data_only(tmp_path):
    smoke_test("model", unpack(tmp_path, model_bundle("1.0.0")), "1.0.0")


@pytest.mark.parametrize(
    "files",
    [
        {"people.param": b"7767517\n"},  # sin pesos
        {"people.param": b"otro\n", "people.bin": b"x"},
        {"people.param": b"7767517\n", "people.bin": b""},
        {"people.param": b"7767517\n", "people.bin": b"x", "carga.py": b"print()"},
        {"people.param": b"7767517\n", "people.bin": b"x", "pesos.pt": b"x"},
        {"notas.txt": b"x"},
    ],
)
def test_model_smoke_rejects_incomplete_or_executable_content(tmp_path, files):
    directory = unpack(tmp_path, bundle(files))
    with pytest.raises(DeployError) as caught:
        smoke_test("model", directory, "1.0.0")
    assert (caught.value.code, caught.value.status) == ("smoke_failed", "FAILED")


@pytest.mark.parametrize("name", ["../fuera.bin", "/etc/fuera.bin", "a/../../fuera.bin"])
def test_extraction_never_writes_outside_the_slot(tmp_path, name):
    with pytest.raises(DeployError):
        unpack(tmp_path, bundle({name: b"x"}))
    assert not (tmp_path / "fuera.bin").exists()


def test_extraction_rejects_links(tmp_path):
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w") as archive:
        link = tarfile.TarInfo("enlace")
        link.type, link.linkname = tarfile.SYMTYPE, "../x"
        archive.addfile(link)
    with pytest.raises(DeployError):
        unpack(tmp_path, buffer.getvalue())


def test_agent_smoke_imports_the_new_version_and_checks_it(tmp_path):
    directory = unpack(tmp_path, agent_bundle("0.2.0"))
    smoke_test("agent", directory, "0.2.0")
    with pytest.raises(DeployError, match="no coincide"):
        smoke_test("agent", directory, "0.3.0")
    (directory / "spazia_node" / "service.py").write_text("raise RuntimeError\n", encoding="utf-8")
    with pytest.raises(DeployError, match="importar"):
        smoke_test("agent", directory, "0.2.0")


def test_downloaded_file_must_match_size_and_hash(tmp_path):
    path = tmp_path / "a"
    path.write_bytes(b"abc")
    digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    assert matches(path, 3, digest)
    assert not matches(path, 4, digest) and not matches(path, 3, "0" * 64)
    assert not matches(tmp_path / "no-existe", 3, digest)


@pytest.mark.parametrize("url", ["http://example.invalid/a", "${aws:iot:s3-presigned-url:https://x}", "file:///a"])
def test_download_only_uses_https_and_hides_the_url(tmp_path, url):
    with pytest.raises(FetchError) as caught:
        asyncio.run(http_fetch(url, tmp_path / "a", 10))
    assert url not in str(caught.value)
