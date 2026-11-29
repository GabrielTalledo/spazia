# Flota del núcleo en F5 (SPEC-027, ADR-0028, INV-12). Política aparte, como core_iot_jobs. Por ADR-0014 y ADR-0028
# el núcleo sigue sin iot:Create*, Attach* ni Detach* (IotLeastPrivilegeTest): la firma de la CSR y los vínculos los
# hace el aprovisionador (persistent/node_provisioner.tf, acciones rotate_issue y detach); el núcleo revoca con
# UpdateCertificate (IotQuarantineCertificate en iam.tf) y aquí solo suma publicar el certificado emitido.
#
# El despliegue por etapas no necesita más: la etapa 1 sale de node.fleet_group (SPEC-027) y cada trabajo apunta a
# las cosas elegidas, con CreateJob, DescribeJobExecution, CancelJob y CancelJobExecution de core_iot_jobs. Sin grupos de
# cosas, DescribeJob ni ListJobExecutionsForJob, el rol no recibe esos permisos.

data "aws_iam_policy_document" "core_iot_fleet" {
  # Paso (4) de ADR-0028: el certificado emitido (solo la parte pública) va al tópico propio del nodo.
  statement {
    sid       = "IotPublishIssuedCertificate"
    actions   = ["iot:Publish"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:topic/${local.project}/${var.environment}/v1/*/cert/issued"]
  }
}

resource "aws_iam_role_policy" "core_iot_fleet" {
  count = local.core_on ? 1 : 0

  name   = "${local.names.core_role}-iot-fleet"
  role   = aws_iam_role.core[0].id
  policy = data.aws_iam_policy_document.core_iot_fleet.json
}
