# Pruebas del límite de permisos y de la CI por OIDC (SPEC-003 R36, R37) con
# proveedor simulado: no llaman a AWS. Las políticas se leen del JSON que el
# plan enviaría y la confianza, de los bloques de aws_iam_policy_document.

mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_iam_user" {
    defaults = { arn = "arn:aws:iam::111111111111:user/operador" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_resource "aws_iam_policy" {
    defaults = { arn = "arn:aws:iam::111111111111:policy/simulada" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111111111111:role/simulado" }
  }
  mock_resource "aws_iam_openid_connect_provider" {
    defaults = { arn = "arn:aws:iam::111111111111:oidc-provider/token.actions.githubusercontent.com" }
  }
}

variables {
  state_bucket_suffix    = "abc123"
  ci_repository          = "propietario/repositorio"
  ci_repository_owner_id = "1234"
  ci_repository_id       = "5678"
}

run "limite_protege_el_estado" {
  command = plan

  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      st.Effect == "Deny" && !can(st.Condition) &&
      flatten([st.Resource]) == ["arn:aws:s3:::tesis-spazia-shared-tfstate-abc123"] &&
      length(setsubtract(["s3:DeleteBucket", "s3:DeleteBucketPolicy", "s3:PutBucketVersioning", "s3:PutLifecycleConfiguration"], flatten([st.Action]))) == 0
    ])
    error_message = "El límite debe negar sin condición borrar el depósito real del estado, su política, sus versiones y su ciclo de vida (R36)."
  }

  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      st.Effect == "Deny" && !can(st.Condition) &&
      contains(flatten([st.Action]), "s3:DeleteObjectVersion") &&
      contains(flatten([st.Resource]), "arn:aws:s3:::tesis-spazia-shared-tfstate-abc123/*")
    ])
    error_message = "El límite debe negar borrar versiones de cualquier objeto del depósito del estado (R36)."
  }

  # Toda negación incondicional que alcance un borrado de objetos del depósito
  # debe limitarse a *.tfstate: el bloqueo nativo necesita borrar *.tflock.
  assert {
    condition = jsonencode(sort(flatten([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement : [
        for r in flatten([st.Resource]) : r
        if r == "*" || startswith(r, "arn:aws:s3:::tesis-spazia-shared-tfstate-abc123/")
      ]
      if st.Effect == "Deny" && !can(st.Condition) && length(setintersection(["s3:DeleteObject", "s3:Delete*", "s3:*", "*"], flatten([st.Action]))) > 0
    ]))) == jsonencode(["arn:aws:s3:::tesis-spazia-shared-tfstate-abc123/*.tfstate"])
    error_message = "s3:DeleteObject debe negarse sobre el depósito del estado solo en *.tfstate: el bloqueo nativo borra *.tflock (R36)."
  }

  assert {
    condition     = !strcontains(aws_iam_policy.boundary.policy, "tesis-spazia-tfstate")
    error_message = "El límite no debe apuntar al patrón antiguo tesis-spazia-tfstate*, que no coincide con el depósito real."
  }

  # Session Manager en la instancia del núcleo (SPEC-003 R18) necesita los canales
  # ssmmessages y ec2messages; sin ellos el límite bloquea AmazonSSMManagedInstanceCore.
  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      st.Effect == "Allow" && length(setsubtract(["ssm:*", "ssmmessages:*", "ec2messages:*"], flatten([st.Action]))) == 0
    ])
    error_message = "El límite debe permitir ssm, ssmmessages y ec2messages para Session Manager (R18)."
  }

  assert {
    condition     = length(replace(aws_iam_policy.boundary.policy, "/\\s/", "")) <= 6144
    error_message = "El límite supera los 6144 caracteres de una política administrada."
  }

  # Ningún rol bajo el límite puede ampliar a otro rol base ni el suyo propio
  # (06 apoyo paso 6): abrir la confianza de -ci a un PR rompería R37.
  assert {
    condition = alltrue([
      for rol in ["tesis-spazia-deploy", "tesis-spazia-ci", "tesis-spazia-ci-plan", "tesis-spazia-read"] :
      anytrue([
        for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
        st.Effect == "Deny" && !can(st.Condition) &&
        contains(flatten([st.Resource]), "arn:aws:iam::111111111111:role/${rol}") &&
        length(setsubtract(["iam:UpdateAssumeRolePolicy", "iam:PutRolePolicy", "iam:AttachRolePolicy", "iam:DeleteRole"], flatten([st.Action]))) == 0
      ])
    ])
    error_message = "El límite debe impedir cambiar la confianza, las políticas o borrar los roles deploy, ci, ci-plan y read (ALTA-1)."
  }

  # Configurar el depósito equivale a desprotegerlo: TLS, acceso público,
  # cifrado, ACL y réplica quedan fuera del alcance de los roles (MEDIA-1).
  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      st.Effect == "Deny" && !can(st.Condition) &&
      flatten([st.Resource]) == ["arn:aws:s3:::tesis-spazia-shared-tfstate-abc123"] &&
      length(setsubtract([
        "s3:PutBucketPolicy", "s3:PutBucketPublicAccessBlock", "s3:PutEncryptionConfiguration",
        "s3:PutBucketOwnershipControls", "s3:PutBucketAcl", "s3:PutReplicationConfiguration",
      ], flatten([st.Action]))) == 0
    ])
    error_message = "El límite debe negar cambiar la política, el bloqueo público, el cifrado, la propiedad, las ACL y la réplica del depósito del estado."
  }

  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      st.Effect == "Allow" && !can(st.Condition) && flatten([st.Resource]) == ["*"] &&
      contains(flatten([st.Action]), "iam:SimulatePrincipalPolicy")
    ])
    error_message = "El límite debe admitir iam:SimulatePrincipalPolicy para comprobar la barrera con el perfil de lectura (MEDIA-2)."
  }
}

run "oidc_con_sub_numerico" {
  command = plan

  assert {
    condition = toset(one([
      for c in data.aws_iam_policy_document.confianza_ci.statement[0].condition : c.values
      if c.variable == "token.actions.githubusercontent.com:sub"
    ])) == toset(["repo:propietario@1234/repositorio@5678:ref:refs/heads/main"])
    error_message = "tesis-spazia-ci debe confiar solo en main con sub numérico repo:<dueño>@<id>/<repo>@<id> (R37)."
  }

  assert {
    condition = toset(one([
      for c in data.aws_iam_policy_document.confianza_ci_plan.statement[0].condition : c.values
      if c.variable == "token.actions.githubusercontent.com:sub"
      ])) == toset([
      "repo:propietario@1234/repositorio@5678:pull_request",
      "repo:propietario@1234/repositorio@5678:ref:refs/heads/main",
    ])
    error_message = "tesis-spazia-ci-plan debe confiar en los PR y en main, con sub numérico (R37)."
  }

  assert {
    condition = alltrue(flatten([
      for doc in [data.aws_iam_policy_document.confianza_ci, data.aws_iam_policy_document.confianza_ci_plan] : [
        for c in doc.statement[0].condition : [
          for v in c.values : can(regex("^repo:[^@/:*]+@[0-9]+/[^@/:*]+@[0-9]+:[^*]+$", v))
        ] if c.variable == "token.actions.githubusercontent.com:sub"
      ]
    ]))
    error_message = "Todo sub debe tener el formato numérico y ningún comodín (R37)."
  }

  assert {
    condition = alltrue([
      for doc in [data.aws_iam_policy_document.confianza_ci, data.aws_iam_policy_document.confianza_ci_plan] :
      anytrue([for c in doc.statement[0].condition : c.variable == "token.actions.githubusercontent.com:aud" && toset(c.values) == toset(["sts.amazonaws.com"])])
    ])
    error_message = "Ambos roles de la CI deben exigir la audiencia sts.amazonaws.com."
  }
}

run "rol_de_plan_solo_lectura" {
  command = plan

  override_resource {
    target = aws_iam_policy.deploy
    values = { arn = "arn:aws:iam::111111111111:policy/tesis-spazia-deploy-policy" }
  }
  override_resource {
    target = aws_iam_policy.dev_read
    values = { arn = "arn:aws:iam::111111111111:policy/tesis-spazia-dev-read" }
  }
  override_resource {
    target = aws_iam_policy.ci_plan
    values = { arn = "arn:aws:iam::111111111111:policy/tesis-spazia-ci-plan-policy" }
  }
  override_resource {
    target = aws_iam_policy.boundary
    values = { arn = "arn:aws:iam::111111111111:policy/tesis-spazia-boundary" }
  }

  assert {
    condition     = aws_iam_role.ci_plan.name == "tesis-spazia-ci-plan" && aws_iam_role.ci_plan.permissions_boundary == "arn:aws:iam::111111111111:policy/tesis-spazia-boundary"
    error_message = "El rol de plan debe llamarse tesis-spazia-ci-plan y llevar el límite de permisos."
  }

  assert {
    condition = toset([
      aws_iam_role_policy_attachment.ci_plan_view_only.policy_arn,
      aws_iam_role_policy_attachment.ci_plan.policy_arn,
      ]) == toset([
      "arn:aws:iam::aws:policy/job-function/ViewOnlyAccess",
      "arn:aws:iam::111111111111:policy/tesis-spazia-ci-plan-policy",
    ])
    error_message = "El rol de plan solo lleva ViewOnlyAccess y su política de lectura; nunca la de despliegue."
  }

  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.ci_plan.policy).Statement :
      st.Effect == "Allow" && flatten([st.Action]) == ["s3:GetObject"] &&
      flatten([st.Resource]) == ["arn:aws:s3:::tesis-spazia-shared-tfstate-abc123/*/terraform.tfstate"]
    ])
    error_message = "El rol de plan debe leer */terraform.tfstate del depósito del estado (BAJA-3)."
  }

  # Solo lecturas; la única excepción es kms:Decrypt, y solo a través de SSM.
  assert {
    condition = alltrue(flatten([
      for st in jsondecode(aws_iam_policy.ci_plan.policy).Statement : [
        for a in flatten([st.Action]) : can(regex("^[a-z0-9]+:(Get|List|Describe|View)[A-Za-z*]*$", a)) || (
          a == "kms:Decrypt" && try(st.Condition.StringEquals["kms:ViaService"], "") == "ssm.us-east-1.amazonaws.com"
        )
      ] if st.Effect == "Allow"
    ]))
    error_message = "La política del rol de plan solo puede permitir Get, List, Describe y View, y kms:Decrypt solo vía SSM."
  }

  # Todo recurso acotado a Spazia; «*» solo para acciones sin recurso en la API.
  assert {
    condition = alltrue(flatten([
      for st in jsondecode(aws_iam_policy.ci_plan.policy).Statement : [
        for r in flatten([st.Resource]) : (
          strcontains(r, "tesis-spazia") || strcontains(r, "tesis_spazia") || can(regex("^arn:aws:(iam|kms|budgets|cloudfront)[^*]*:111111111111:", r)) || r == "arn:aws:ssm:us-east-1:111111111111:association/*"
          || (r == "*" && contains([["ssm:DescribeParameters"], ["cloudfront:GetPublicKey", "cloudfront:GetKeyGroup"]], flatten([st.Action])))
        )
      ] if st.Effect == "Allow"
    ]))
    error_message = "Cada recurso del rol de plan debe ser de Spazia o de la cuenta; «*» solo para ssm:DescribeParameters y cloudfront:GetPublicKey (sin recurso en la API)."
  }

  assert {
    condition = alltrue(flatten([
      for st in jsondecode(aws_iam_policy.ci_plan.policy).Statement : [
        for r in flatten([st.Resource]) : !startswith(r, "arn:aws:ssm:") || contains(["arn:aws:ssm:us-east-1:111111111111:parameter/tesis-spazia/prod/*", "arn:aws:ssm:us-east-1:111111111111:document/tesis-spazia-*", "arn:aws:ssm:us-east-1:111111111111:association/*"], r)
      ] if st.Effect == "Allow"
    ]))
    error_message = "El rol de plan solo lee parámetros bajo /tesis-spazia/prod/, documentos tesis-spazia-* y asociaciones."
  }

  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.ci_plan.policy).Statement :
      st.Effect == "Deny" && contains(flatten([st.Action]), "s3:Put*") && contains(flatten([st.Action]), "s3:Delete*") &&
      contains(flatten([st.Resource]), "arn:aws:s3:::tesis-spazia-shared-tfstate-abc123/*")
    ])
    error_message = "El rol de plan debe negar explícitamente escribir o borrar en el depósito del estado."
  }

  assert {
    condition     = aws_iam_role_policy_attachment.ci.policy_arn == "arn:aws:iam::111111111111:policy/tesis-spazia-deploy-policy"
    error_message = "tesis-spazia-ci conserva la política de despliegue (sin renombre ni recreación)."
  }

  assert {
    condition     = contains(keys(output.role_arns), "ci_plan") && output.role_arns["ci_plan"] == aws_iam_role.ci_plan.arn
    error_message = "La salida role_arns debe exponer el ARN de tesis-spazia-ci-plan para la CI (BAJA-1)."
  }
}

run "r39_limite_admite_solo_el_secreto_administrado_de_la_base" {
  command = plan

  assert {
    condition = anytrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      st.Effect == "Allow" &&
      toset(flatten([st.Action])) == toset(["secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"]) &&
      flatten([st.Resource]) == ["arn:aws:secretsmanager:us-east-1:111111111111:secret:rds!db-*"]
    ])
    error_message = "El límite debe admitir GetSecretValue y DescribeSecret solo sobre secret:rds!db-* de la cuenta (R39)."
  }

  assert {
    condition = alltrue([
      for st in jsondecode(aws_iam_policy.boundary.policy).Statement :
      !(st.Effect == "Allow" && anytrue([for a in flatten([st.Action]) : startswith(a, "secretsmanager:") && (a == "secretsmanager:*" || endswith(a, "*"))]))
    ])
    error_message = "El límite no debe admitir secretsmanager:* ni comodines de acción (R39)."
  }
}
