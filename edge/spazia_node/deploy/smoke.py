"""Extracción segura y prueba de humo de un artefacto antes de conmutar (D-07, D-26, SPEC-023 R10).

El modelo es solo datos (NCNN): nunca se aceptan formatos ejecutables o serializados. La carga real del detector
se comprueba después, en la salud del servicio.
"""

from __future__ import annotations

import subprocess
import sys
import tarfile
from pathlib import Path, PurePosixPath

from ..signing import DeployError

MAX_MEMBERS = 2000
MAX_EXTRACTED_BYTES = 512 * 1024 * 1024
MODEL_SUFFIXES = {".param", ".bin", ".json", ".yaml", ".txt", ".md"}
NCNN_MAGIC = "7767517"
AGENT_TIMEOUT_S = 60
_IMPORT_AGENT = (
    "import pathlib,sys\n"
    "root = pathlib.Path(sys.argv[1]).resolve()\n"
    "sys.path.insert(0, str(root))\n"
    "import spazia_node, spazia_node.service\n"
    "assert root in pathlib.Path(spazia_node.__file__).resolve().parents\n"
    "print(spazia_node.__version__)\n"
)


def _fail(detail: str) -> DeployError:
    return DeployError("smoke_failed", detail)


def _inside(name: str) -> bool:
    parts = PurePosixPath(name.replace("\\", "/")).parts
    return bool(parts) and ".." not in parts and parts[0] != "/" and ":" not in parts[0]


def extract(archive: Path, target: Path) -> None:
    """Solo archivos y carpetas dentro de `target`, con tope de cantidad y de tamaño."""
    try:
        with tarfile.open(archive) as bundle:
            members = bundle.getmembers()
            if len(members) > MAX_MEMBERS or sum(m.size for m in members) > MAX_EXTRACTED_BYTES:
                raise _fail("El paquete excede los límites de extracción.")
            if not all(m.isfile() or m.isdir() for m in members):
                raise _fail("El paquete contiene enlaces o archivos especiales.")
            if not all(_inside(m.name) for m in members):
                raise _fail("El paquete intenta escribir fuera de su carpeta.")
            if hasattr(tarfile, "data_filter"):  # ausente en versiones antiguas del intérprete
                bundle.extractall(target, filter="data")
            else:
                bundle.extractall(target)
    except (tarfile.TarError, OSError) as error:
        raise _fail("El paquete no se pudo extraer.") from error


def check_model(directory: Path) -> None:
    files = [p for p in directory.rglob("*") if p.is_file()]
    if any(p.suffix not in MODEL_SUFFIXES for p in files):
        raise _fail("El modelo contiene archivos que no son datos.")
    params = [p for p in files if p.suffix == ".param"]
    if not params:
        raise _fail("El modelo no trae una definición NCNN.")
    for param in params:
        with param.open("rb") as handle:
            head = handle.readline(32).strip()
        weights = param.with_suffix(".bin")
        if head != NCNN_MAGIC.encode() or not weights.is_file() or weights.stat().st_size == 0:
            raise _fail("El modelo NCNN está incompleto o no tiene el formato esperado.")


def check_agent(directory: Path, version: str) -> None:
    """Importa el agente nuevo en un proceso aparte y comprueba que declara la versión firmada."""
    try:
        run = subprocess.run(
            [sys.executable, "-I", "-B", "-c", _IMPORT_AGENT, str(directory)],
            capture_output=True,
            text=True,
            timeout=AGENT_TIMEOUT_S,
            cwd=directory,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        raise _fail("La versión del agente no respondió a la prueba de humo.") from error
    if run.returncode != 0:
        raise _fail("La versión del agente no se pudo importar.")
    if run.stdout.strip() != version:
        raise _fail("La versión del paquete no coincide con la firmada.")


def smoke_test(kind: str, directory: Path, version: str) -> None:
    if kind == "model":
        check_model(directory)
    else:
        check_agent(directory, version)
