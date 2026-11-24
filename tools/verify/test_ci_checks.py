"""Pruebas de ci_checks: autor de los commits y atribución en mensajes, título y cuerpo del PR.

Todo ocurre en repositorios temporales (gitio.ROOT apunta a ellos). Las frases de atribución se arman por
concatenación para que este archivo no dispare los controles de términos al subirse.
Uso: python -X utf8 tools/verify/test_ci_checks.py
"""
from __future__ import annotations

import contextlib
import io
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

import ci_checks
import gitio

AUTHOR = "Autor Prueba"
COAUTHOR = "Co-" + "authored-by: Otro <otro@example.test>"
GENERATED = "Gene" + "rated with una herramienta"
NOREPLY = "no" + "reply@example.test"


def run_git(root: pathlib.Path, *args: str, author: str = AUTHOR) -> str:
    env = {**os.environ, "GIT_AUTHOR_NAME": author, "GIT_COMMITTER_NAME": author,
           "GIT_AUTHOR_EMAIL": "autor@example.test", "GIT_COMMITTER_EMAIL": "autor@example.test"}
    result = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, check=True, env=env)
    return result.stdout.strip()


class RepoTemporal(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = pathlib.Path(tmp.name)
        patch = mock.patch.object(gitio, "ROOT", self.root)
        patch.start()
        self.addCleanup(patch.stop)
        run_git(self.root, "init", "-q", "-b", "main")
        self.base = self.commit("chore: base")

    def commit(self, message: str, author: str = AUTHOR, name: str = "a.txt") -> str:
        (self.root / name).write_text(message, encoding="utf-8")
        run_git(self.root, "add", name, author=author)
        run_git(self.root, "commit", "-q", "-m", message, author=author)
        return run_git(self.root, "rev-parse", "HEAD")

    def problems(self, texts: dict[str, str] | None = None, author: str = AUTHOR) -> list[str]:
        revisions, _ = ci_checks.effective_revisions(f"{self.base}..HEAD")
        return ci_checks.find_problems(ci_checks.read_commits(revisions), author, texts or {})


class Commits(RepoTemporal):
    def test_commits_limpios_pasan(self):
        self.commit("feat(edge): primer cambio")
        self.commit("fix(edge): segundo cambio")
        self.assertEqual(self.problems(), [])

    def test_autor_distinto(self):
        self.commit("feat(edge): bueno")
        self.commit("feat(edge): ajeno", author="Otra Persona")
        found = self.problems()
        self.assertEqual(len(found), 1)
        self.assertIn("Otra Persona", found[0])

    def test_sin_autor_esperado_no_se_comprueba(self):
        self.commit("feat(edge): ajeno", author="Otra Persona")
        self.assertEqual(self.problems(author=""), [])

    def test_atribuciones_en_el_mensaje(self):
        for trailer in (COAUTHOR, GENERATED, NOREPLY):
            with self.subTest(trailer=trailer):
                self.commit(f"feat(edge): cambio\n\n{trailer}")
                self.assertEqual(len(self.problems()), 1)
                run_git(self.root, "reset", "-q", "--hard", self.base)

    def test_solo_cuentan_los_commits_del_rango(self):
        self.base_with_bad = self.commit(f"feat(edge): viejo\n\n{COAUTHOR}")
        self.base = self.base_with_bad
        self.commit("feat(edge): nuevo")
        self.assertEqual(self.problems(), [])

    def test_las_fusiones_no_se_revisan(self):
        run_git(self.root, "checkout", "-q", "-b", "rama")
        self.commit("feat(edge): en la rama", name="b.txt")
        run_git(self.root, "checkout", "-q", "main")
        self.commit("fix(edge): en main")
        run_git(self.root, "merge", "-q", "--no-ff", "-m", "Merge de prueba", "rama", author="Fusionador")
        self.assertEqual(self.problems(), [])


class TextoDelPr(RepoTemporal):
    def test_titulo_y_cuerpo_limpios(self):
        self.commit("feat(edge): cambio")
        self.assertEqual(self.problems({"titulo": "feat: cambio", "cuerpo": "Resumen del cambio."}), [])

    def test_cuerpo_con_atribucion(self):
        self.commit("feat(edge): cambio")
        found = self.problems({"titulo": "feat: cambio", "cuerpo": f"Resumen\n\n{GENERATED}"})
        self.assertEqual(len(found), 1)
        self.assertTrue(found[0].startswith("cuerpo"))


class Orden(RepoTemporal):
    def run_main(self, *args: str, **env: str) -> tuple[int, str]:
        buffer = io.StringIO()
        with mock.patch.dict(os.environ, env), contextlib.redirect_stdout(buffer):
            code = ci_checks.main(list(args))
        return code, buffer.getvalue()

    def test_rango_limpio(self):
        self.commit("feat(edge): cambio")
        code, text = self.run_main("--range", f"{self.base}..HEAD", "--author", AUTHOR,
                                   "--text-env", "PR_TITLE", PR_TITLE="feat: cambio")
        self.assertEqual(code, 0)
        self.assertIn("1 commits y 1 textos revisados, 0 hallazgos", text)

    def test_titulo_con_atribucion_falla(self):
        self.commit("feat(edge): cambio")
        code, text = self.run_main("--range", f"{self.base}..HEAD", "--text-env", "PR_TITLE",
                                   PR_TITLE=f"feat: cambio {GENERATED}")
        self.assertEqual(code, 1)
        self.assertIn("PR_TITLE", text)

    def test_variable_ausente_cuenta_como_vacia(self):
        self.commit("feat(edge): cambio")
        with mock.patch.dict(os.environ):
            os.environ.pop("PR_BODY", None)
            self.assertEqual(self.run_main("--range", f"{self.base}..HEAD", "--text-env", "PR_BODY")[0], 0)

    def test_origen_inexistente_revisa_solo_el_ultimo(self):
        self.commit(f"feat(edge): cambio\n\n{COAUTHOR}")
        code, text = self.run_main("--range", f"{'0' * 40}..HEAD", "--author", AUTHOR)
        self.assertEqual(code, 1)
        self.assertIn("aviso", text)
        self.assertIn("1 commits", text)

    def test_origen_desconocido_con_commit_limpio(self):
        self.commit("feat(edge): cambio")
        code, text = self.run_main("--range", f"{'a' * 40}..HEAD", "--author", AUTHOR)
        self.assertEqual(code, 0)
        self.assertIn("aviso", text)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
