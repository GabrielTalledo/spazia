"""Pruebas de scripts/provision-node con doble inyectable, sin red (R36, RNF-12, INV-06)."""
import contextlib
import importlib.machinery
import importlib.util
import io
import json
import os
import stat
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("provision-node")
_loader = importlib.machinery.SourceFileLoader("provision_node", str(SCRIPT))
_spec = importlib.util.spec_from_loader("provision_node", _loader)
pn = importlib.util.module_from_spec(_spec)
_loader.exec_module(pn)

SPACE_A, SPACE_B = "11111111-1111-1111-1111-111111111111", "22222222-2222-2222-2222-222222222222"


class ProvisionTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        t = Path(self.tmp.name)
        self.double, self.keys, self.seed = t / "double.json", t / "keys", t / "seed.json"
        self.write_seed([{"seed_key": "a", "space_id": SPACE_A, "emulated": True},
                         {"seed_key": "b", "space_id": SPACE_B, "emulated": True}])
        os.environ[pn.DOUBLE_ENV] = str(self.double)
        os.environ[pn.SESSION_ENV] = "sesion-de-prueba"
        self.addCleanup(os.environ.pop, pn.DOUBLE_ENV, None)
        self.addCleanup(os.environ.pop, pn.SESSION_ENV, None)

    def write_seed(self, nodes):
        self.seed.write_text(json.dumps({"nodes": nodes}), encoding="utf-8")

    def run_main(self):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = pn.main(["--seed-file", str(self.seed), "--key-dir", str(self.keys), "--env", "prod"])
        return code, out.getvalue(), err.getvalue()

    def state(self):
        return json.loads(self.double.read_text(encoding="utf-8"))

    def test_first_run_creates_everything(self):
        code, out, _ = self.run_main()
        s = self.state()
        self.assertEqual(code, 0)
        self.assertEqual(len(s["things"]), 2)
        for name, t in s["things"].items():
            self.assertIn(name, s["nodes"])  # Thing = node_id (INV-06)
            self.assertEqual(t["type"], "tesis-spazia-prod-node")
            self.assertEqual(len(t["principals"]), 1)
            self.assertEqual(s["certificates"][t["principals"][0]]["policies"], ["tesis-spazia-prod-node"])
            self.assertTrue(s["nodes"][name]["is_emulated"])
        self.assertLessEqual(len(out.splitlines()), 10)

    def test_second_run_has_no_mutations(self):
        self.run_main()
        before = len(self.state()["calls"])
        self.run_main()
        s = self.state()
        muts = {"create_thing", "create_certificate", "attach_policy", "attach_principal", "register_node", "assign_node"}
        self.assertEqual([c for c in s["calls"][before:] if c["op"] in muts], [])
        self.assertEqual((len(s["things"]), len(s["certificates"]), len(s["nodes"])), (2, 2, 2))

    def test_missing_certificate_is_restored_only(self):
        self.run_main()
        s = self.state()
        name = next(iter(s["things"]))
        s["things"][name]["principals"] = []
        self.double.write_text(json.dumps(s), encoding="utf-8")
        before = len(s["calls"])
        self.run_main()
        ops = [c["op"] for c in self.state()["calls"][before:] if c["op"] in
               {"create_thing", "register_node", "assign_node", "create_certificate", "attach_policy", "attach_principal"}]
        self.assertEqual(sorted(ops), ["attach_policy", "attach_principal", "create_certificate"])
        self.assertEqual(len(self.state()["things"]), 2)
        self.assertEqual(len(list(self.keys.iterdir())), 3)  # la clave anterior no se sobrescribe

    def test_changed_space_only_assigns(self):
        self.run_main()
        before = len(self.state()["calls"])
        self.write_seed([{"seed_key": "a", "space_id": SPACE_B, "emulated": True},
                         {"seed_key": "b", "space_id": SPACE_B, "emulated": True}])
        self.run_main()
        ops = [c["op"] for c in self.state()["calls"][before:] if c["op"] in {"assign_node", "create_thing", "register_node"}]
        self.assertEqual(ops, ["assign_node"])

    def test_private_key_never_printed_and_mode_0600(self):
        _, out, err = self.run_main()
        files = list(self.keys.iterdir())
        self.assertEqual(len(files), 2)
        for f in files:
            material = f.read_text(encoding="utf-8")
            self.assertNotIn(material, out + err)
            self.assertNotIn(material, self.double.read_text(encoding="utf-8"))
            if os.name == "posix":
                self.assertEqual(stat.S_IMODE(f.stat().st_mode), 0o600)
        self.assertNotIn("sesion-de-prueba", out + err)

    def test_missing_session_fails_without_mutations(self):
        os.environ[pn.SESSION_ENV] = ""
        code, _, err = self.run_main()
        self.assertNotEqual(code, 0)
        self.assertIn(pn.SESSION_ENV, err)
        self.assertFalse(self.double.exists())

    def test_output_capped_at_ten_lines(self):
        self.write_seed([{"seed_key": f"k{i}", "space_id": SPACE_A, "emulated": True} for i in range(15)])
        _, out, _ = self.run_main()
        self.assertLessEqual(len(out.splitlines()), 10)


if __name__ == "__main__":
    sys.exit(unittest.main(verbosity=0))
