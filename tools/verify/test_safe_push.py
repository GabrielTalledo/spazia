"""Pruebas de safe_push: comprobación de core.hooksPath en el paso 1 y vida de la marca del paso 9.

Todo ocurre en repositorios temporales (gitio.ROOT apunta a ellos); nunca se toca el repositorio real.
Uso: python -X utf8 tools/verify/test_safe_push.py
"""
from __future__ import annotations

import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock

import gitio
import safe_push

HERE = pathlib.Path(__file__).resolve().parent
NONCE_ENV = safe_push.TOKEN_VARIABLE


def run_git(root: pathlib.Path, *args: str) -> str:
    result = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, check=True)
    return result.stdout.strip()


def make_repo(root: pathlib.Path, branch: str = "feat/prueba") -> str:
    run_git(root, "init", "-q", "-b", branch)
    run_git(root, "config", "user.email", "autor@example.test")
    run_git(root, "config", "user.name", "Autor")
    (root / "a.txt").write_text("1", encoding="utf-8")
    run_git(root, "add", "a.txt")
    run_git(root, "commit", "-q", "-m", "chore: base")
    return run_git(root, "rev-parse", "HEAD")


class RepoTemporal(unittest.TestCase):
    """Cada prueba corre con un repositorio temporal como raíz y sin la configuración global del usuario."""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self._tmp.name)
        self.addCleanup(self._tmp.cleanup)
        env = mock.patch.dict(os.environ, {"GIT_CONFIG_GLOBAL": os.devnull, "GIT_CONFIG_NOSYSTEM": "1"})
        env.start()
        self.addCleanup(env.stop)
        root = mock.patch.object(gitio, "ROOT", self.root)
        root.start()
        self.addCleanup(root.stop)
        self.head = make_repo(self.root)


class PasoUnoHooksPath(RepoTemporal):
    def test_sin_hooks_path_falla(self):
        errors = safe_push.step_clean_tree("").errors
        self.assertEqual(len(errors), 1)
        self.assertIn("core.hooksPath", errors[0])
        self.assertIn("sin definir", errors[0])

    def test_otro_valor_falla(self):
        run_git(self.root, "config", "core.hooksPath", "otro")
        errors = safe_push.step_clean_tree("").errors
        self.assertEqual(len(errors), 1)
        self.assertIn("«otro»", errors[0])

    def test_valor_correcto_pasa(self):
        run_git(self.root, "config", "core.hooksPath", ".githooks")
        self.assertEqual(safe_push.step_clean_tree("").errors, [])

    def test_sigue_rechazando_main_y_arbol_sucio(self):
        run_git(self.root, "config", "core.hooksPath", ".githooks")
        run_git(self.root, "checkout", "-q", "-b", "main")
        (self.root / "a.txt").write_text("2", encoding="utf-8")
        self.assertEqual(len(safe_push.step_clean_tree("").errors), 2)


class MarcaDelPaso9(RepoTemporal):
    def setUp(self):
        super().setUp()
        self.nonce = safe_push.create_mark()
        env = mock.patch.dict(os.environ, {NONCE_ENV: self.nonce})
        env.start()
        self.addCleanup(env.stop)

    def rewrite(self, **changes):
        data = json.loads(safe_push.mark_path().read_text(encoding="utf-8"))
        data.update(changes)
        safe_push.mark_path().write_text(json.dumps(data), encoding="utf-8")

    def test_vigencia_de_a_lo_mas_120_segundos(self):
        self.assertLessEqual(safe_push.MARK_TTL_SECONDS, 120)

    def test_lleva_nonce_aleatorio_hora_y_commit(self):
        data = json.loads(safe_push.mark_path().read_text(encoding="utf-8"))
        self.assertEqual(data["nonce"], self.nonce)
        self.assertGreaterEqual(len(self.nonce), 32)
        self.assertNotEqual(safe_push.create_mark(), self.nonce)
        self.assertEqual(data["head"], self.head)
        self.assertLess(abs(time.time() - data["time"]), 60)

    def test_marca_valida(self):
        self.assertEqual(safe_push.check_mark([self.head]), (True, ""))

    def test_sin_nonce_en_el_entorno(self):
        with mock.patch.dict(os.environ, {NONCE_ENV: ""}):
            ok, reason = safe_push.check_mark([self.head])
        self.assertFalse(ok)
        self.assertIn("no coincide", reason)

    def test_nonce_distinto(self):
        with mock.patch.dict(os.environ, {NONCE_ENV: "0" * 32}):
            self.assertFalse(safe_push.check_mark([self.head])[0])

    def test_vencida(self):
        self.rewrite(time=time.time() - safe_push.MARK_TTL_SECONDS - 1)
        ok, reason = safe_push.check_mark([self.head])
        self.assertFalse(ok)
        self.assertIn("venció", reason)

    def test_commit_que_no_es_el_verificado(self):
        ok, reason = safe_push.check_mark(["f" * 40])
        self.assertFalse(ok)
        self.assertIn("commit", reason)

    def test_varias_referencias_todas_deben_coincidir(self):
        self.assertFalse(safe_push.check_mark([self.head, "f" * 40])[0])

    def test_sin_archivo(self):
        safe_push.mark_path().unlink()
        self.assertIn("no hay marca", safe_push.check_mark([self.head])[1])

    def test_se_borra_al_usarla(self):
        self.assertTrue(safe_push.check_mark([self.head], consume=True)[0])
        self.assertFalse(safe_push.mark_path().exists())
        self.assertFalse(safe_push.check_mark([self.head], consume=True)[0])

    def test_una_comprobacion_fallida_no_la_borra(self):
        with mock.patch.dict(os.environ, {NONCE_ENV: ""}):
            self.assertFalse(safe_push.check_mark([self.head], consume=True)[0])
        self.assertTrue(safe_push.mark_path().exists())
        self.assertFalse(safe_push.check_mark(["f" * 40], consume=True)[0])
        self.assertTrue(safe_push.mark_path().exists())

    def test_sin_consumir_la_deja(self):
        self.assertTrue(safe_push.check_mark([self.head])[0])
        self.assertTrue(safe_push.mark_path().exists())

    def test_accion_check_mark_de_la_linea_de_ordenes(self):
        self.assertEqual(safe_push.main(["check-mark", "--sha", self.head, "--consume"]), 0)
        self.assertEqual(safe_push.main(["check-mark", "--sha", self.head, "--consume"]), 1)


@unittest.skipUnless(shutil.which("sh"), "hace falta sh para ejecutar el hook")
class HookPrePush(RepoTemporal):
    """Ejecuta el hook real contra una copia de las herramientas dentro del repositorio temporal."""

    ZERO = "0" * 40

    def setUp(self):
        super().setUp()
        shutil.copytree(HERE.parents[1] / ".githooks", self.root / ".githooks")
        shutil.copytree(HERE, self.root / "tools" / "verify", ignore=shutil.ignore_patterns("__pycache__"))
        (self.root / ".dev" / "policy").mkdir(parents=True)
        self.nonce = safe_push.create_mark()

    def run_hook(self, lines: str, nonce: str | None = None) -> subprocess.CompletedProcess:
        env = {**os.environ, "GIT_CONFIG_GLOBAL": os.devnull, NONCE_ENV: self.nonce if nonce is None else nonce}
        return subprocess.run(["sh", str(self.root / ".githooks" / "pre-push"), "origin", "x"], input=lines,
                              cwd=self.root, env=env, capture_output=True, text=True, check=False)

    def ref(self, remote: str = "refs/heads/feat/prueba", sha: str | None = None) -> str:
        return f"refs/heads/feat/prueba {sha or self.head} {remote} {self.ZERO}\n"

    def test_con_marca_pasa_y_se_consume(self):
        self.assertEqual(self.run_hook(self.ref()).returncode, 0)
        self.assertFalse(safe_push.mark_path().exists())
        second = self.run_hook(self.ref())
        self.assertEqual(second.returncode, 1)
        self.assertIn("no hay marca", second.stderr)

    def test_sin_el_nonce_del_entorno_rechaza(self):
        result = self.run_hook(self.ref(), nonce="")
        self.assertEqual(result.returncode, 1)
        self.assertTrue(safe_push.mark_path().exists())

    def test_push_a_main_rechaza_sin_gastar_la_marca(self):
        result = self.run_hook(self.ref("refs/heads/main"))
        self.assertEqual(result.returncode, 1)
        self.assertIn("main", result.stderr)
        self.assertTrue(safe_push.mark_path().exists())

    def test_borrar_una_referencia_rechaza(self):
        result = self.run_hook(f"(delete) {self.ZERO} refs/heads/feat/prueba {self.head}\n")
        self.assertEqual(result.returncode, 1)
        self.assertIn("borrar", result.stderr)

    def test_commit_distinto_del_verificado_rechaza(self):
        self.assertEqual(self.run_hook(self.ref(sha="f" * 40)).returncode, 1)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
