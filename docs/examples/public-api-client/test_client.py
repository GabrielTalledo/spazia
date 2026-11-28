"""Prueba del verificador de firmas del ejemplo (SPEC-022 R11): python -m unittest -v test_client"""

import unittest

from client import TOLERANCE_S, verify_webhook

SECRET = "demo-ejemplo"
BODY = b'{"specversion":"1.0","id":"1"}'
SENT = 1_800_000_000
# Vector fijo: base64(HMAC-SHA256(SECRET, "1800000000." + BODY)), calculado fuera del cliente.
HEADERS = {"Webhook-Timestamp": str(SENT), "Webhook-Signature": "v1,Wdxm0UohnRXQ+jKb0SM77VX3z0o9FInMqgmW7jkUFrE="}


class VerifyWebhookTest(unittest.TestCase):
    def test_accepts_the_exact_body(self):
        self.assertTrue(verify_webhook(SECRET, HEADERS, BODY, SENT + 10))

    def test_header_names_ignore_case(self):
        lowered = {name.lower(): value for name, value in HEADERS.items()}
        self.assertTrue(verify_webhook(SECRET, lowered, BODY, SENT))

    def test_rejects_an_altered_body_or_secret(self):
        self.assertFalse(verify_webhook(SECRET, HEADERS, BODY.replace(b'"1"}', b'"2"}'), SENT))
        self.assertFalse(verify_webhook(SECRET + "x", HEADERS, BODY, SENT))

    def test_rejects_a_stale_or_missing_timestamp(self):
        self.assertFalse(verify_webhook(SECRET, HEADERS, BODY, SENT + TOLERANCE_S + 1))
        self.assertFalse(verify_webhook(SECRET, {}, BODY, SENT))


if __name__ == "__main__":
    unittest.main()
