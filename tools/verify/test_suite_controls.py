"""Pruebas de suite_controls: cada caso que debilita o aparta pruebas se detecta, y lo legítimo no se marca.

Uso: python -X utf8 tools/verify/test_suite_controls.py
Las marcas se arman por concatenación para que este archivo no se marque a sí mismo al subirse.
"""
from __future__ import annotations

import pathlib
import sys
import unittest

import gitio
import suite_controls as sc

DISABLED = "@" + "Disabled"
ENABLED_IF = "@" + "EnabledIf"
ASSUME = "assume" + "True(ready);"
IMPORTORSKIP = "pytest." + "importorskip('torch')"

# Una línea por cada alternativa de SKIP_MARKERS. Ninguna literal contiene la marca completa.
EVERY_SKIP_MARKER = {
    "junit-disabled": "@" + "Disabled",
    "junit-ignore": "@" + "Ignore",
    "js-skip": "it." + "skip('a', fn);",
    "js-only-it": "it." + "only('a', fn);",
    "js-only-test": "test." + "only('a', fn);",
    "js-only-describe": "describe." + "only('a', fn);",
    "js-xit": "x" + "it('a', fn);",
    "js-xdescribe": "x" + "describe('a', fn);",
    "js-xtest": "x" + "test('a', fn);",
    "js-fixme": "test." + "fixme('a');",
    "pytest-mark-skip": "@pytest.mark." + "skip(reason='a')",
    "pytest-skip": "pytest." + "skip('a')",
    "pytest-expected-failure": "@pytest.mark." + "x" + "fail",
    "go-skip": "t." + "Skip(\"a\")",
    "go-skipnow": "t." + "SkipNow()",
    "junit-assume-true": "assume" + "True(ready);",
    "junit-assume-false": "assume" + "False(busy);",
    "junit-assume-that": "assume" + "That(a, is(b));",
    "junit-assumptions": "Assump" + "tions.assuming" + "That(ready, () -> check());",
    "junit-enabled-if": "@" + "EnabledIf('ok')",
    "junit-disabled-if": "@" + "DisabledIf('ci')",
    "pytest-importorskip": "pytest." + "importorskip('torch')",
}


def change(path: str, status: str = "M", added: list[str] | None = None, removed: list[str] | None = None):
    lines = [(i + 1, text) for i, text in enumerate(added or [])]
    return gitio.Change(path=path, status=status, added=lines, removed=list(removed or []))


def kinds(changes) -> list[str]:
    return [case.kind for case in sc.evaluate(changes)]


class DebilitamientoDePruebas(unittest.TestCase):
    def test_archivo_de_prueba_borrado(self):
        self.assertEqual(kinds([change("backend/src/test/java/FooTest.java", "D")]), ["deleted-test"])

    def test_marca_que_desactiva(self):
        self.assertEqual(kinds([change("backend/src/test/java/FooTest.java", added=[DISABLED])]), ["skip-marker"])

    def test_supuestos_que_omiten(self):
        for line in (ASSUME, ENABLED_IF + '("x")', IMPORTORSKIP):
            with self.subTest(line=line):
                self.assertEqual(kinds([change("x/src/test/FooTest.java", added=[line])]), ["skip-marker"])

    def test_every_skip_marker_is_detected(self):
        for name, line in EVERY_SKIP_MARKER.items():
            with self.subTest(marker=name):
                cases = sc.evaluate([change("x/src/test/FooTest.java", added=["// previa", line])])
                self.assertEqual([c.kind for c in cases], ["skip-marker"])
                self.assertEqual(cases[0].path, "x/src/test/FooTest.java")

    def test_one_case_per_marked_line(self):
        self.assertEqual(kinds([change("x/src/test/FooTest.java", added=[DISABLED, "int a = 1;", ASSUME])]),
                         ["skip-marker", "skip-marker"])

    def test_ordinary_lines_are_not_flagged(self):
        ordinary = ["it('suma', () => {", "const resumed = assumed + 1;", "skipped = []", "sys.exit(1)",
                    "await context('x')", "describe('omitir pasos', fn);", "int assumption = 3;"]
        for line in ordinary:
            with self.subTest(line=line):
                self.assertEqual(kinds([change("web/src/__tests__/a.test.ts", added=[line])]), [])

    def test_removing_a_marker_is_not_flagged(self):
        self.assertEqual(kinds([change("x/src/test/FooTest.java", added=[], removed=[DISABLED, ASSUME])]), [])

    def test_marker_in_production_code_is_not_flagged(self):
        self.assertEqual(kinds([change("backend/src/main/java/Foo.java", added=[DISABLED, ASSUME])]), [])

    def test_this_file_does_not_flag_itself(self):
        # Garantiza que las marcas de arriba siguen armadas por concatenación al subir este archivo.
        lines = pathlib.Path(__file__).read_text(encoding="utf-8").splitlines()
        self.assertEqual(kinds([change("tools/verify/test_suite_controls.py", "A", added=lines)]), [])

    def test_menos_aserciones(self):
        cases = kinds([change("tools/verify/test_a.py", added=["assert a == 1"],
                              removed=["assert a == 1", "assert b == 2"])])
        self.assertEqual(cases, ["fewer-assertions"])

    def test_mismas_aserciones_no_se_marcan(self):
        self.assertEqual(kinds([change("tools/verify/test_a.py", added=["assert a == 1"], removed=["assert a == 2"])]),
                         [])

    def test_expectativa_y_codigo(self):
        cases = kinds([change("tools/verify/test_alpha.py", added=["assert a == 2"], removed=["assert a == 1"]),
                       change("tools/verify/alpha.py", added=["x = 2"])])
        self.assertEqual(cases, ["expectation-and-code"])

    def test_sin_pruebas_tocadas(self):
        self.assertEqual(kinds([change("backend/src/main/java/Foo.java", added=["int x = 1;"])]), [])


class ExclusionesPorConfiguracion(unittest.TestCase):
    def test_pom_excluye_pruebas(self):
        cases = sc.evaluate([change("backend/pom.xml", added=["<excludes>", "<exclude>**/*IT.java</exclude>"])])
        self.assertEqual([c.kind for c in cases], ["skip-marker"])
        self.assertIn("pom.xml", cases[0].path)
        self.assertIn("línea 1", cases[0].detail)

    def test_pom_excluye_una_dependencia_no_se_marca(self):
        self.assertEqual(kinds([change("backend/pom.xml", added=["<excludes>", "<exclude>",
                                                                "<groupId>org.projectlombok</groupId>"])]), [])

    def test_pom_sin_exclusiones(self):
        self.assertEqual(kinds([change("backend/pom.xml", added=["<version>1.2.3</version>"])]), [])

    def test_vitest_exclude(self):
        self.assertEqual(kinds([change("frontend/vitest.config.ts", added=["    exclude: ['src/**/*.test.ts'],"])]),
                         ["skip-marker"])

    def test_vite_test_path_ignore(self):
        self.assertEqual(kinds([change("frontend/vite.config.ts", added=["testPathIgnorePatterns: ['a']"])]),
                         ["skip-marker"])

    def test_pytest_deselect_y_k_not(self):
        for line in ('addopts = --deselect tests/test_a.py', 'addopts = -k "not slow"', "norecursedirs = legacy"):
            with self.subTest(line=line):
                self.assertEqual(kinds([change("edge/pytest.ini", added=[line])]), ["skip-marker"])

    def test_pyproject_y_setup_cfg(self):
        for path in ("edge/pyproject.toml", "edge/setup.cfg"):
            with self.subTest(path=path):
                self.assertEqual(kinds([change(path, added=["addopts = --ignore=tests/slow"])]), ["skip-marker"])

    def test_comentario_no_se_marca(self):
        self.assertEqual(kinds([change("edge/pytest.ini", added=["# norecursedirs = legacy"])]), [])

    def test_configuracion_borrada_no_se_marca(self):
        self.assertEqual(kinds([change("backend/pom.xml", "D", added=["<excludes>"])]), [])

    def test_otro_archivo_no_se_marca(self):
        self.assertEqual(kinds([change("docs/notas.md", added=["exclude: algo", "norecursedirs"])]), [])

    # --- pom.xml
    def test_pom_every_exclusion_form(self):
        forms = {
            "lone exclude": ["<exclude>**/*Slow*.java</exclude>"],
            "excludes without children": ["<excludes>"],
            "everything on one line": ["<excludes><exclude>**/*IT.java</exclude></excludes>"],
            "after other lines": ["<plugin>", "<configuration>", "<excludes>", "<exclude>**/*IT.java</exclude>"],
        }
        for name, added in forms.items():
            with self.subTest(form=name):
                self.assertEqual(kinds([change("services/api/pom.xml", added=added)]), ["skip-marker"])

    def test_pom_dependency_exclusion_is_not_flagged(self):
        forms = {
            "groupId on the next lines": ["<exclude>", "<groupId>org.x</groupId>"],
            "artifactId on the next lines": ["<excludes>", "<exclude>", "<artifactId>lib</artifactId>"],
            "dependency on one line": ["<excludes><exclude><artifactId>lib</artifactId></exclude></excludes>"],
        }
        for name, added in forms.items():
            with self.subTest(form=name):
                self.assertEqual(kinds([change("backend/pom.xml", added=added)]), [])

    def test_pom_maven_exclusions_are_not_flagged(self):
        self.assertEqual(kinds([change("backend/pom.xml", added=["<exclusions>", "<exclusion>"])]), [])

    def test_pom_commented_out_is_not_flagged(self):
        self.assertEqual(kinds([change("backend/pom.xml", added=["<!-- <excludes> -->"])]), [])

    def test_new_pom_with_exclusion_is_flagged(self):
        self.assertEqual(kinds([change("backend/pom.xml", "A", added=["<exclude>**/*IT.java</exclude>"])]),
                         ["skip-marker"])

    def test_removing_an_exclusion_is_not_flagged(self):
        self.assertEqual(kinds([change("backend/pom.xml", added=[], removed=["<excludes>"])]), [])

    # --- vitest, vite y jest
    def test_js_every_exclusion_form(self):
        cases = {
            "vitest.config.ts": "exclude: ['src/legacy/**'],",
            "vitest.config.mts": "exclude : ['src/legacy/**'],",
            "vite.config.js": "test: { exclude: ['a'] },",
            "jest.config.js": "testPathIgnorePatterns: ['/legacy/'],",
            "jest.config.ts": "  testPathIgnorePatterns: [\"/legacy/\"],",
        }
        for name, line in cases.items():
            with self.subTest(file=name):
                self.assertEqual(kinds([change(f"frontend/{name}", added=[line])]), ["skip-marker"])

    def test_config_files_at_the_repository_root(self):
        self.assertEqual(kinds([change("vitest.config.ts", added=["exclude: ['a']"])]), ["skip-marker"])
        self.assertEqual(kinds([change("pom.xml", added=["<exclude>**/*IT.java</exclude>"])]), ["skip-marker"])

    def test_js_lines_without_exclusion_are_not_flagged(self):
        for line in ("include: ['src/**/*.test.ts'],", "environment: 'jsdom',", "excludeFoo: 1,",
                     "setupFiles: ['./setup.ts'],"):
            with self.subTest(line=line):
                self.assertEqual(kinds([change("frontend/vitest.config.ts", added=[line])]), [])

    def test_js_comments_are_not_flagged(self):
        for line in ("// exclude: ['a']", "/* testPathIgnorePatterns: [] */", " * exclude: ['a']"):
            with self.subTest(line=line):
                self.assertEqual(kinds([change("frontend/jest.config.js", added=[line])]), [])

    def test_exclusion_in_unrelated_config_is_not_flagged(self):
        # tsconfig y package.json usan «exclude», pero no apartan pruebas por sí mismos.
        for path in ("frontend/tsconfig.json", "frontend/package.json", "frontend/src/app.config.ts"):
            with self.subTest(path=path):
                self.assertEqual(kinds([change(path, added=["exclude: ['node_modules']", "\"exclude\": [\"a\"]"])]),
                                 [])

    # --- pytest
    def test_pytest_every_exclusion_form(self):
        cases = {
            "deselect": "addopts = -ra --deselect tests/test_a.py::test_b",
            "deselect with equals sign": 'addopts = "--deselect=tests/test_a.py::test_b"',
            "ignore": "addopts = --ignore tests/slow",
            "ignore with equals sign": "addopts = --ignore=tests/slow",
            "ignore-glob": "addopts = --ignore-glob=*slow*",
            "-k not": "addopts = -ra -k 'not slow'",
            "-k not without quotes": "addopts = -k not slow",
            "-k= not": 'addopts = -k="not slow"',
            "at the start of the line": "-k not slow",
            "norecursedirs": "norecursedirs = legacy build",
        }
        for name, line in cases.items():
            with self.subTest(form=name):
                self.assertEqual(kinds([change("edge/pytest.ini", added=[line])]), ["skip-marker"])

    def test_pytest_lines_without_exclusion_are_not_flagged(self):
        for line in ("addopts = -ra -q", "testpaths = tests", "python_files = test_*.py",
                     'addopts = -k "notable"', "addopts = --ignored-dirs", "addopts = --keep-duplicates"):
            with self.subTest(line=line):
                self.assertEqual(kinds([change("edge/pytest.ini", added=[line])]), [])

    def test_pytest_comments_are_not_flagged(self):
        for line in ("# addopts = --deselect a", "; addopts = --ignore=tests/slow", "  # -k not slow"):
            with self.subTest(line=line):
                self.assertEqual(kinds([change("edge/setup.cfg", added=[line])]), [])

    # --- el detalle del caso
    def test_detail_cites_line_and_text(self):
        pom = gitio.Change(path="backend/pom.xml", status="M",
                           added=[(40, "<plugin>"), (41, "    <excludes>"), (42, "<exclude>**/*IT.java</exclude>")])
        case = sc.evaluate([pom])[0]
        self.assertEqual(case.kind, "skip-marker")
        self.assertIn("línea 41", case.detail)
        self.assertIn("<excludes>", case.detail)
        self.assertEqual(str(case), f"backend/pom.xml: [skip-marker] {case.detail}")

    def test_one_change_set_accumulates_exclusion_and_deletion(self):
        found = kinds([change("backend/pom.xml", added=["<exclude>**/*IT.java</exclude>"]),
                       change("backend/src/test/java/FooIT.java", "D")])
        self.assertEqual(sorted(found), ["deleted-test", "skip-marker"])


class DecisionRegistrada(unittest.TestCase):
    def test_exige_id_de_requisito(self):
        self.assertTrue(sc.decision_recorded("fix: x\n\nDecisión: se retira la prueba por RF-12, aprobado por QA"))
        self.assertFalse(sc.decision_recorded("fix: x\n\nDecisión: se retira la prueba"))

    def test_tipos_que_piden_aprobacion(self):
        self.assertEqual(sc.APPROVAL_KINDS, {"deleted-test", "skip-marker", "fewer-assertions"})


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
