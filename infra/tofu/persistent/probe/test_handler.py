"""Pruebas unitarias de la sonda (R9, R10): sin AWS ni red."""

import json
import unittest

import handler

ENV = {"STATE_PARAMETER": "/state", "FAILURES_PARAMETER": "/failures"}


class FakeSsm:
    def __init__(self, state=None, failures=0):
        self.values = {"/failures": str(failures)}
        if state is not None:
            self.values["/state"] = json.dumps(state)

    def get_parameter(self, Name):
        if Name not in self.values:
            raise KeyError(Name)
        return {"Parameter": {"Value": self.values[Name]}}

    def put_parameter(self, Name, Value, **_):
        self.values[Name] = Value


class FakeCloudWatch:
    def __init__(self):
        self.names = []

    def put_metric_data(self, Namespace, MetricData):
        self.names = [m["MetricName"] for m in MetricData]


class FakeAutoscaling:
    def __init__(self):
        self.marked = []

    def describe_auto_scaling_groups(self, AutoScalingGroupNames):
        return {"AutoScalingGroups": [{"Instances": [{"InstanceId": "i-0123"}]}]}

    def set_instance_health(self, InstanceId, **_):
        self.marked.append(InstanceId)


class Response:
    def __init__(self, status):
        self.status = status

    def __enter__(self):
        return self

    def __exit__(self, *_):
        return False


def opener_status(status):
    return lambda url, timeout: Response(status)


def opener_error(url, timeout):
    raise OSError("sin conexión")


ON = {"power_on": True, "cdn_domain": "cdn.example.test", "asg_name": "grupo"}


class SondaTest(unittest.TestCase):
    def test_apagado_solo_latido(self):
        ssm, cw, asg = FakeSsm({"power_on": False}), FakeCloudWatch(), FakeAutoscaling()
        summary = handler.run(ENV, ssm, cw, asg, opener_error)
        self.assertEqual(sorted(cw.names), ["EnvironmentOn", "Heartbeat"])
        self.assertFalse(summary["powered_on"])
        self.assertEqual(asg.marked, [])

    def test_sin_estado_cuenta_como_apagado(self):
        cw = FakeCloudWatch()
        handler.run(ENV, FakeSsm(None), cw, FakeAutoscaling(), opener_error)
        self.assertNotIn("Success", cw.names)

    def test_falla_tres_veces_marca_no_sana(self):
        ssm, cw, asg = FakeSsm(ON), FakeCloudWatch(), FakeAutoscaling()
        for _ in range(2):
            handler.run(ENV, ssm, cw, asg, opener_status(503))
        self.assertEqual(asg.marked, [])
        summary = handler.run(ENV, ssm, cw, asg, opener_status(503))
        self.assertEqual(asg.marked, ["i-0123"])
        self.assertTrue(summary["unhealthy_marked"])
        self.assertEqual(ssm.values["/failures"], "0")

    def test_exito_reinicia_la_racha(self):
        ssm, cw, asg = FakeSsm(ON, failures=2), FakeCloudWatch(), FakeAutoscaling()
        handler.run(ENV, ssm, cw, asg, opener_status(200))
        self.assertEqual(ssm.values["/failures"], "0")
        self.assertEqual(asg.marked, [])
        self.assertIn("Success", cw.names)


if __name__ == "__main__":
    unittest.main()
