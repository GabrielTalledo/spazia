"""Aprovisionador de nodos (FE-52, ADR-0014): único lugar con permisos de creación en IoT.

El núcleo lo invoca con `issue` (Thing + certificado desde la CSR) y `attach_policy` (vínculo
certificado-Thing y certificado-política del nodo); desde F5 (ADR-0028), `rotate_issue` (certificado nuevo
de una cosa existente, ya vinculado) y `detach` (separa un certificado revocado de la cosa y de la política). Valida cada entrada antes de llamar a IoT: el
identificador del nodo es un UUID y el del certificado, 64 hexadecimales. La clave privada nunca llega.
"""

import os
import re
import uuid

import boto3

CERT_ID = re.compile(r"^[0-9a-f]{64}$")
MAX_CSR_BYTES = 4096


def _node_id(value):
    """Nombre del Thing: UUID canónico en minúsculas (INV-06)."""
    parsed = uuid.UUID(str(value))
    if str(parsed) != str(value):
        raise ValueError("nodeId no es un UUID canónico")
    return str(parsed)


def _certificate_id(value):
    if not isinstance(value, str) or not CERT_ID.match(value):
        raise ValueError("certificateId inválido")
    return value


def _csr(value):
    if not isinstance(value, str) or len(value.encode()) > MAX_CSR_BYTES or "BEGIN CERTIFICATE REQUEST" not in value:
        raise ValueError("csr inválida")
    return value


def issue(iot, node_id, csr, thing_type):
    """Registra el Thing (idempotente) y emite el certificado activo desde la CSR."""
    iot.create_thing(thingName=node_id, thingTypeName=thing_type)
    created = iot.create_certificate_from_csr(certificateSigningRequest=csr, setAsActive=True)
    return {"certificateId": created["certificateId"], "certificatePem": created["certificatePem"]}


def attach_policy(iot, node_id, certificate_id, policy_name, arn_base):
    """Vincula el certificado con el Thing y con la política común de los nodos."""
    cert_arn = f"{arn_base}:cert/{certificate_id}"
    iot.describe_thing(thingName=node_id)
    iot.attach_policy(policyName=policy_name, target=cert_arn)
    iot.attach_thing_principal(thingName=node_id, principal=cert_arn)
    return {"attached": True}


def rotate_issue(iot, node_id, csr, policy_name):
    """Rotación (ADR-0028 paso 3): la cosa debe existir; emite el certificado activo y lo vincula."""
    iot.describe_thing(thingName=node_id)
    created = iot.create_certificate_from_csr(certificateSigningRequest=csr, setAsActive=True)
    cert_arn = created["certificateArn"]
    iot.attach_policy(policyName=policy_name, target=cert_arn)
    iot.attach_thing_principal(thingName=node_id, principal=cert_arn)
    return {"certificateId": created["certificateId"], "certificatePem": created["certificatePem"]}


def detach(iot, node_id, certificate_id, policy_name, arn_base):
    """Separación tras revocar (ADR-0028 paso 6, baja FE-53); el núcleo ya lo revocó con UpdateCertificate."""
    cert_arn = f"{arn_base}:cert/{certificate_id}"
    iot.detach_thing_principal(thingName=node_id, principal=cert_arn)
    iot.detach_policy(policyName=policy_name, target=cert_arn)
    return {"detached": True}


def lambda_handler(event, _context, client=None):
    if not isinstance(event, dict):
        raise ValueError("evento inválido")
    iot = client or boto3.client("iot")
    action = event.get("action")
    node_id = _node_id(event.get("nodeId"))
    if action == "issue":
        return issue(iot, node_id, _csr(event.get("csr")), os.environ["THING_TYPE"])
    if action == "attach_policy":
        cert = _certificate_id(event.get("certificateId"))
        return attach_policy(iot, node_id, cert, os.environ["POLICY_NAME"], os.environ["IOT_ARN_BASE"])
    if action == "rotate_issue":
        return rotate_issue(iot, node_id, _csr(event.get("csr")), os.environ["POLICY_NAME"])
    if action == "detach":
        cert = _certificate_id(event.get("certificateId"))
        return detach(iot, node_id, cert, os.environ["POLICY_NAME"], os.environ["IOT_ARN_BASE"])
    raise ValueError("acción no admitida")
