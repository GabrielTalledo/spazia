# Rol de la instancia del núcleo (SPEC-007 R16; SD-12, D-13, INV-13). Todo acotado por ARN;
# solo cuatro acciones llevan «*» porque la API no admite recurso (H3, lista cerrada):
# ecr:GetAuthorizationToken, cloudwatch:PutMetricData (acotada por espacio de nombres),
# ec2:DescribeAddresses y ec2:DescribeInstances. Con AA-04 se agregará solo el registro
# del origen y _acme-challenge (R33). La lectura de AWS/Billing (FE-93) va en la política aparte core_costs.

data "aws_iam_policy_document" "core_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "core" {
  count = local.core_on ? 1 : 0

  name                 = local.names.core_role
  permissions_boundary = local.boundary_arn
  assume_role_policy   = data.aws_iam_policy_document.core_assume.json
}

resource "aws_iam_instance_profile" "core" {
  count = local.core_on ? 1 : 0

  name = local.names.core_role
  role = aws_iam_role.core[0].name
}

# Session Manager sin SSH (R18 de SPEC-003). La política administrada es de AWS, no de la cuenta.
resource "aws_iam_role_policy_attachment" "core_ssm" {
  count = local.core_on ? 1 : 0

  role       = aws_iam_role.core[0].name
  policy_arn = "arn:${local.partition}:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

data "aws_iam_policy_document" "core" {
  statement {
    sid       = "ReadEnvironmentParameters"
    actions   = ["ssm:GetParameter", "ssm:GetParameters", "ssm:GetParametersByPath"]
    resources = [local.parameter_arn_prefix, "${local.parameter_arn_prefix}/*"]
  }

  statement {
    sid       = "PullCoreImage"
    actions   = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"]
    resources = [local.persistent.repository_arn]
  }

  statement {
    sid       = "ConsumeIngestQueue"
    actions   = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes", "sqs:GetQueueUrl"]
    resources = [local.persistent.ingest_queue_arn]
  }

  statement {
    sid       = "InspectDeadLetterQueue"
    actions   = ["sqs:GetQueueAttributes", "sqs:GetQueueUrl"]
    resources = [local.persistent.ingest_dlq_arn]
  }

  statement {
    sid     = "WriteOwnBuckets"
    actions = ["s3:GetObject", "s3:PutObject"]
    resources = [
      for b in values(local.persistent.buckets) : "arn:${local.partition}:s3:::${b}/*"
    ]
  }

  # Borrar el original tras procesarlo y las variantes de una foto retirada (ADR-0013); solo en el
  # depósito de fotos y sus dos prefijos. La clave privada de firma se lee con ReadEnvironmentParameters
  # (photos/signing-private-key) y se descifra con la clave administrada aws/ssm, sin kms:Decrypt propio.
  statement {
    sid     = "DeletePhotoObjects"
    actions = ["s3:DeleteObject"]
    resources = [
      "arn:${local.partition}:s3:::${local.persistent.buckets.photos}/incoming/*",
      "arn:${local.partition}:s3:::${local.persistent.buckets.photos}/media/*",
    ]
  }

  # Reportes con enlace firmado (ADR-0015): solo el prefijo reports/ del depósito de reportes; la
  # URL firmada se emite con las credenciales del rol, por lo que basta GetObject y PutObject.
  statement {
    sid     = "ReportObjects"
    actions = ["s3:GetObject", "s3:PutObject"]
    resources = [
      "arn:${local.partition}:s3:::${local.persistent.reports_bucket}/reports/*",
    ]
  }

  # Sesiones de prueba (ADR-0011): el documento de órdenes escribe los tokens aquí y en ninguna otra ruta.
  statement {
    sid       = "WriteTestSessionTokens"
    actions   = ["ssm:PutParameter"]
    resources = ["${local.parameter_arn_prefix}/test-sessions/*"]
  }

  statement {
    sid     = "ListOwnBuckets"
    actions = ["s3:ListBucket"]
    resources = [
      for b in values(local.persistent.buckets) : "arn:${local.partition}:s3:::${b}"
    ]
  }

  statement {
    sid       = "AssociateOwnAddress"
    actions   = ["ec2:AssociateAddress"]
    resources = ["arn:${local.partition}:ec2:${var.region}:${local.account_id}:elastic-ip/*", "arn:${local.partition}:ec2:${var.region}:${local.account_id}:instance/*"]
    condition {
      test     = "StringEquals"
      variable = "aws:ResourceTag/project"
      values   = [local.project]
    }
  }

  statement {
    sid       = "WriteContainerLogs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.core.arn}:*"]
  }

  # IoT del núcleo (LOTE-F1-06 decisión 10, RNF-12): sombra, órdenes y corte de certificado.
  # Sin iot:Create*, iot:Attach* ni iot:Delete*: el aprovisionamiento (LOTE-F1-08) crea los things.
  # thing/* y cert/* NO se pueden acotar (AUD-F1-13, ADR-0014): los things se llaman por UUID
  # (INV-06) y IoT no admite aws:ResourceTag ni iot:ResourceTag sobre things ni certificados
  # (solo grupos, tipos, reglas, trabajos y perfiles). Se compensa con la alarma de
  # persistent/iot_audit.tf sobre UpdateCertificate fuera de este rol.
  statement {
    sid       = "IotShadow"
    actions   = ["iot:UpdateThingShadow", "iot:GetThingShadow", "iot:ListThingPrincipals"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:thing/*"]
  }

  statement {
    sid       = "IotPublishCommands"
    actions   = ["iot:Publish"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:topic/${local.project}/${var.environment}/v1/*/commands"]
  }

  statement {
    sid       = "IotQuarantineCertificate"
    actions   = ["iot:UpdateCertificate"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:cert/*"]
  }

  # Alta de nodos (FE-52, ADR-0014): el núcleo no crea en IoT; invoca al aprovisionador, que tiene su propia IAM.
  statement {
    sid       = "InvokeNodeProvisioner"
    actions   = ["lambda:InvokeFunction"]
    resources = ["arn:${local.partition}:lambda:${var.region}:${local.account_id}:function:${local.name_prefix}-node-provisioner"]
  }

  # Asistente (F4, ADR-0018, AA-07): la clave del proveedor (llm/api-key y llm/alt-api-key, puede no existir) la carga
  # el tesista como SecureString. La lee ReadEnvironmentParameters (ssm:GetParameter sobre /tesis-spazia/<env>/*) y,
  # como la clave de fotos, se descifra con la clave administrada aws/ssm sin kms:Decrypt propio.

  # Baja en un clic (ADR-0020, DPR-032): las claves HMAC (<ruta>/email/unsubscribe-hmac/<kid>) se leen con
  # ReadEnvironmentParameters. El descifrado se limita a SSM y al contexto de cifrado de ese prefijo; la clave
  # aws/ssm no admite alias en el plan de la CI, por eso key/* con ambas condiciones y sin kms:Encrypt ni Grant.
  statement {
    sid       = "DecryptUnsubscribeKeys"
    actions   = ["kms:Decrypt"]
    resources = ["arn:${local.partition}:kms:${var.region}:${local.account_id}:key/*"]
    condition {
      test     = "StringEquals"
      variable = "kms:ViaService"
      values   = ["ssm.${var.region}.amazonaws.com"]
    }
    condition {
      test     = "StringLike"
      variable = "kms:EncryptionContext:PARAMETER_ARN"
      values   = ["${local.parameter_arn_prefix}/email/unsubscribe-hmac/*"]
    }
  }

  # Modelos firmados (F4, ADR-0021): URL prefirmada de lectura solo del prefijo models/ de artefactos.
  statement {
    sid       = "ModelArtifactObjects"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["arn:${local.partition}:s3:::${local.persistent.buckets.artifacts}/models/*"]
  }

  # Vista instantánea (ADR-0023, ADR-0024 P4, INV-07): cliente MQTT efímero por WebSocket con SigV4. Con
  # credenciales del rol, IoT evalúa esta política IAM y no una política IoT. Solo conecta con su prefijo
  # y solo recibe imágenes bajo snapshots/; sin publicar.
  statement {
    sid       = "IotSnapshotConnect"
    actions   = ["iot:Connect"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:client/${local.name_prefix}-snap-*"]
  }

  statement {
    sid       = "IotSnapshotSubscribe"
    actions   = ["iot:Subscribe"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:topicfilter/${local.project}/${var.environment}/v1/*/snapshots/*"]
  }

  statement {
    sid       = "IotSnapshotReceive"
    actions   = ["iot:Receive"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:topic/${local.project}/${var.environment}/v1/*/snapshots/*"]
  }

  # El «*» de IAM también casaría con filtros MQTT comodín (+/snapshots/#); se niegan (PV-07 g, INV-06).
  statement {
    sid     = "DenyWildcardTopicFilters"
    effect  = "Deny"
    actions = ["iot:Subscribe"]
    resources = [
      "arn:${local.partition}:iot:${var.region}:${local.account_id}:topicfilter/*#*",
      "arn:${local.partition}:iot:${var.region}:${local.account_id}:topicfilter/*+*",
    ]
  }

  # Acciones sin recurso (H3, lista cerrada).
  statement {
    sid       = "IotDescribeEndpoint"
    actions   = ["iot:DescribeEndpoint"]
    resources = ["*"]
  }

  statement {
    sid       = "EcrLoginToken"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  statement {
    sid       = "DescribeForBoot"
    actions   = ["ec2:DescribeAddresses", "ec2:DescribeInstances"]
    resources = ["*"]
  }

  # Secreto del administrador (R39, ADR-0009): solo con el modo bootstrap activo y por ARN exacto.
  dynamic "statement" {
    for_each = local.db_bootstrap_active ? [1] : []
    content {
      sid       = "ReadDbMasterSecret"
      actions   = ["secretsmanager:GetSecretValue"]
      resources = [local.db_master_secret_arn]
    }
  }

  statement {
    sid       = "PublishCoreMetrics"
    actions   = ["cloudwatch:PutMetricData"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "cloudwatch:namespace"
      values   = ["Spazia/Core"]
    }
  }
}

resource "aws_iam_role_policy" "core" {
  count = local.core_on ? 1 : 0

  name   = "${local.names.core_role}-policy"
  role   = aws_iam_role.core[0].id
  policy = data.aws_iam_policy_document.core.json
}

resource "aws_cloudwatch_log_group" "core" {
  name              = "/${local.project}/${var.environment}/core"
  retention_in_days = var.log_retention_days
}

# Despliegue de modelos por IoT Jobs (F4, ADR-0021). Va en una política aparte para que la del núcleo conserve su
# garantía de no crear en IoT (AUD-F1-13): solo trabajos del proyecto (job/tesis-spazia-*) y, por exigencia de
# CreateJob, las cosas destino (UUID, INV-06; IoT no admite acotarlas por etiqueta); además, pasar el rol de Jobs y
# leer el vencimiento de certificados (cert_expiry). Sin crear tipos, certificados ni cosas.
data "aws_iam_policy_document" "core_iot_jobs" {
  statement {
    sid = "IotJobsDeploy"
    # CancelJobExecution (F5-04): cancela la ejecución de una sola cosa en el despliegue por etapas, sin cancelar el trabajo.
    actions = ["iot:CreateJob", "iot:DescribeJobExecution", "iot:CancelJob", "iot:CancelJobExecution"]
    resources = [
      "arn:${local.partition}:iot:${var.region}:${local.account_id}:job/${local.project}-*",
      "arn:${local.partition}:iot:${var.region}:${local.account_id}:thing/*",
    ]
  }

  # CreateJob con presignedUrlConfig exige pasar el rol de la URL prefirmada (model_jobs.tf), solo hacia IoT.
  statement {
    sid       = "PassJobsPresignRole"
    actions   = ["iam:PassRole"]
    resources = [local.jobs_presign_role_arn]
    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["iot.amazonaws.com"]
    }
  }

  # Tarea cert_expiry (SD-09, SPEC-023 R16): solo lectura del vencimiento; cert/* no se acota (AUD-F1-13).
  statement {
    sid       = "IotCertificateExpiry"
    actions   = ["iot:DescribeCertificate"]
    resources = ["arn:${local.partition}:iot:${var.region}:${local.account_id}:cert/*"]
  }
}

resource "aws_iam_role_policy" "core_iot_jobs" {
  count = local.core_on ? 1 : 0

  name   = "${local.names.core_role}-iot-jobs"
  role   = aws_iam_role.core[0].id
  policy = data.aws_iam_policy_document.core_iot_jobs.json
}

# Costo de nube del tablero (FE-93, SPEC-020 §2.2): el núcleo lee AWS/Billing EstimatedCharges por ServiceName con
# GetMetricData (expresión SEARCH) en us-east-1, la única región donde existen esas métricas. Va en una política
# aparte para no ampliar la lista cerrada de acciones con «*» de la política principal (H3). GetMetricData y
# ListMetrics no admiten permisos por recurso (la referencia de autorización de CloudWatch solo lista «*»), y la
# clave cloudwatch:namespace solo aplica a PutMetricData, por lo que no puede acotarse a AWS/Billing. Se acota con
# la clave global aws:RequestedRegion; son lecturas de métricas, sin escritura ni acceso a datos de la aplicación.
data "aws_iam_policy_document" "core_costs" {
  statement {
    sid       = "ReadBillingMetrics"
    actions   = ["cloudwatch:GetMetricData", "cloudwatch:ListMetrics"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "aws:RequestedRegion"
      values   = ["us-east-1"]
    }
  }
}

resource "aws_iam_role_policy" "core_costs" {
  count = local.core_on ? 1 : 0

  name   = "${local.names.core_role}-costs"
  role   = aws_iam_role.core[0].id
  policy = data.aws_iam_policy_document.core_costs.json
}
