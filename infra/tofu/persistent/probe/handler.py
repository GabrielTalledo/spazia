"""Sonda sintética externa (D-19, INV-16, SPEC-007 R8 a R10).

Corre fuera de la VPC, consulta la salud pública por la CDN y publica latido y
resultado como métricas. Con el entorno apagado emite solo el latido (R10); con
3 fallas consecutivas marca la instancia como no sana para que el grupo la
reemplace (R9). No conoce la cabecera secreta: la agrega la CDN (INV-14).
"""

import json
import os
import time
import urllib.request

NAMESPACE = "Spazia/Probe"
HEALTH_PATH = "/api/v1/health"
HTTP_TIMEOUT_SECONDS = 10
FAILURES_TO_UNHEALTHY = 3


def read_state(ssm, name):
    """Lee el estado del entorno (R24); un parámetro ausente o ilegible cuenta como apagado."""
    try:
        raw = ssm.get_parameter(Name=name)["Parameter"]["Value"]
        state = json.loads(raw)
    except Exception:  # noqa: BLE001 - sin estado legible se asume apagado
        return {"power_on": False}
    return state if isinstance(state, dict) else {"power_on": False}


def check_health(domain, opener=urllib.request.urlopen):
    """Devuelve (sana, milisegundos) de GET https://<dominio>/api/v1/health."""
    started = time.monotonic()
    try:
        with opener(f"https://{domain}{HEALTH_PATH}", timeout=HTTP_TIMEOUT_SECONDS) as response:
            healthy = response.status == 200
    except Exception:  # noqa: BLE001 - cualquier error de red o HTTP es una falla
        healthy = False
    return healthy, (time.monotonic() - started) * 1000.0


def metric(name, value, unit="Count"):
    return {"MetricName": name, "Value": value, "Unit": unit}


def read_failures(ssm, name):
    try:
        return int(ssm.get_parameter(Name=name)["Parameter"]["Value"])
    except Exception:  # noqa: BLE001
        return 0


def write_failures(ssm, name, count):
    ssm.put_parameter(Name=name, Value=str(count), Type="String", Overwrite=True)


def mark_unhealthy(autoscaling, group_name):
    """Marca no sana la instancia del grupo (tamaño 1); devuelve si actuó."""
    groups = autoscaling.describe_auto_scaling_groups(AutoScalingGroupNames=[group_name])
    instances = [i for g in groups["AutoScalingGroups"] for i in g["Instances"]]
    for instance in instances:
        autoscaling.set_instance_health(
            InstanceId=instance["InstanceId"],
            HealthStatus="Unhealthy",
            # Respeta la gracia del grupo: una instancia que aun arranca no se reemplaza (INV-16).
            ShouldRespectGracePeriod=True,
        )
    return bool(instances)


def run(env, ssm, cloudwatch, autoscaling, opener=urllib.request.urlopen):
    """Un ciclo de la sonda; devuelve un resumen sin datos sensibles."""
    state = read_state(ssm, env["STATE_PARAMETER"])
    powered_on = bool(state.get("power_on")) and bool(state.get("cdn_domain"))
    metrics = [metric("Heartbeat", 1), metric("EnvironmentOn", 1 if powered_on else 0)]
    summary = {"powered_on": powered_on, "unhealthy_marked": False}

    if not powered_on:
        # R10: apagado, solo latido; se limpia la racha para el siguiente encendido.
        if read_failures(ssm, env["FAILURES_PARAMETER"]) != 0:
            write_failures(ssm, env["FAILURES_PARAMETER"], 0)
    else:
        healthy, latency_ms = check_health(state["cdn_domain"], opener)
        metrics += [metric("Success", 1 if healthy else 0), metric("LatencyMs", latency_ms, "Milliseconds")]
        failures = 0 if healthy else read_failures(ssm, env["FAILURES_PARAMETER"]) + 1
        write_failures(ssm, env["FAILURES_PARAMETER"], failures)
        summary["consecutive_failures"] = failures
        group = state.get("asg_name")
        if failures >= FAILURES_TO_UNHEALTHY and group:
            summary["unhealthy_marked"] = mark_unhealthy(autoscaling, group)
            write_failures(ssm, env["FAILURES_PARAMETER"], 0)

    cloudwatch.put_metric_data(Namespace=NAMESPACE, MetricData=metrics)
    return summary


def lambda_handler(event, context):
    import boto3  # se importa aquí para que las pruebas unitarias no lo necesiten

    env = {k: os.environ[k] for k in ("STATE_PARAMETER", "FAILURES_PARAMETER")}
    return run(env, boto3.client("ssm"), boto3.client("cloudwatch"), boto3.client("autoscaling"))
