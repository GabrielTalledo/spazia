"""Pruebas del aprovisionador de nodos con un cliente de IoT simulado (sin llamar a AWS)."""

import sys
import types
import unittest
from unittest import mock

sys.modules.setdefault("boto3", types.SimpleNamespace(client=mock.Mock()))

import handler  # noqa: E402

NODE = "0190f3b2-7c1a-7d3e-8a55-1234567890ab"
CERT = "a" * 64
CSR = "-----BEGIN CERTIFICATE REQUEST-----\nabc\n-----END CERTIFICATE REQUEST-----\n"
ENV = {"THING_TYPE": "tesis-spazia-prod-node", "POLICY_NAME": "tesis-spazia-prod-node", "IOT_ARN_BASE": "arn:aws:iot:us-east-1:1"}


class HandlerTest(unittest.TestCase):
    def setUp(self):
        patcher = mock.patch.dict("os.environ", ENV)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.iot = mock.Mock()

    def test_issue_crea_thing_y_certificado(self):
        self.iot.create_certificate_from_csr.return_value = {"certificateId": CERT, "certificatePem": "PEM"}
        out = handler.lambda_handler({"action": "issue", "nodeId": NODE, "csr": CSR}, None, self.iot)
        self.assertEqual(out, {"certificateId": CERT, "certificatePem": "PEM"})
        self.iot.create_thing.assert_called_once_with(thingName=NODE, thingTypeName="tesis-spazia-prod-node")
        self.iot.create_certificate_from_csr.assert_called_once_with(certificateSigningRequest=CSR, setAsActive=True)

    def test_attach_vincula_politica_y_thing(self):
        out = handler.lambda_handler({"action": "attach_policy", "nodeId": NODE, "certificateId": CERT}, None, self.iot)
        arn = f"arn:aws:iot:us-east-1:1:cert/{CERT}"
        self.assertEqual(out, {"attached": True})
        self.iot.attach_policy.assert_called_once_with(policyName="tesis-spazia-prod-node", target=arn)
        self.iot.attach_thing_principal.assert_called_once_with(thingName=NODE, principal=arn)

    def test_rotate_issue_emite_y_vincula_sin_crear_thing(self):
        arn = f"arn:aws:iot:us-east-1:1:cert/{CERT}"
        self.iot.create_certificate_from_csr.return_value = {"certificateId": CERT, "certificateArn": arn, "certificatePem": "PEM"}
        out = handler.lambda_handler({"action": "rotate_issue", "nodeId": NODE, "csr": CSR}, None, self.iot)
        self.assertEqual(out, {"certificateId": CERT, "certificatePem": "PEM"})
        self.iot.create_thing.assert_not_called()
        self.iot.describe_thing.assert_called_once_with(thingName=NODE)
        self.iot.attach_policy.assert_called_once_with(policyName="tesis-spazia-prod-node", target=arn)
        self.iot.attach_thing_principal.assert_called_once_with(thingName=NODE, principal=arn)

    def test_rotate_issue_sin_thing_no_emite(self):
        self.iot.describe_thing.side_effect = RuntimeError("ResourceNotFound")
        with self.assertRaises(RuntimeError):
            handler.lambda_handler({"action": "rotate_issue", "nodeId": NODE, "csr": CSR}, None, self.iot)
        self.iot.create_certificate_from_csr.assert_not_called()

    def test_detach_separa_thing_y_politica(self):
        out = handler.lambda_handler({"action": "detach", "nodeId": NODE, "certificateId": CERT}, None, self.iot)
        arn = f"arn:aws:iot:us-east-1:1:cert/{CERT}"
        self.assertEqual(out, {"detached": True})
        self.iot.detach_thing_principal.assert_called_once_with(thingName=NODE, principal=arn)
        self.iot.detach_policy.assert_called_once_with(policyName="tesis-spazia-prod-node", target=arn)

    def test_rechaza_entradas_invalidas(self):
        bad = [
            {"action": "issue", "nodeId": "no-uuid", "csr": CSR},
            {"action": "issue", "nodeId": NODE, "csr": "x"},
            {"action": "attach_policy", "nodeId": NODE, "certificateId": "../cert/*"},
            {"action": "delete", "nodeId": NODE},
            {"action": "rotate_issue", "nodeId": NODE, "csr": "x" * 5000},
            {"action": "rotate_issue", "nodeId": "NO-UUID", "csr": CSR},
            {"action": "detach", "nodeId": NODE, "certificateId": "A" * 64},
        ]
        for event in bad:
            with self.assertRaises(ValueError):
                handler.lambda_handler(event, None, self.iot)
        self.iot.create_thing.assert_not_called()
        self.iot.attach_policy.assert_not_called()
        self.iot.create_certificate_from_csr.assert_not_called()
        self.iot.detach_policy.assert_not_called()


if __name__ == "__main__":
    unittest.main()
