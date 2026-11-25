# Pruebas del presupuesto adoptado (SPEC-003 R31, DLT-020, BAJA-2) con proveedor
# simulado: no llaman a AWS. prevent_destroy no es un atributo del plan, así que
# se comprueba sobre el texto de la configuración.

# Valores simulados con forma válida; no son datos de la cuenta.
mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_partition" {
    defaults = { partition = "aws" }
  }
}

# tofu test no admite import con proveedor simulado; el bloque import se
# comprueba sobre el texto y el plan real lo ejerce (README).
variables {
  adopt_account_budget       = false
  environment                = "test"
  budget_notification_emails = ["avisos@example.com"]
}

run "fuera_de_prod_no_hay_presupuesto" {
  command = plan

  assert {
    condition     = length(aws_budgets_budget.monthly_cost) == 0
    error_message = "Fuera de prod no se gestiona ni se importa el presupuesto de la cuenta."
  }
}

run "en_prod_se_adopta_con_sus_avisos" {
  command = plan

  variables {
    environment = "prod"
  }

  assert {
    condition     = length(aws_budgets_budget.monthly_cost) == 1
    error_message = "En prod debe existir exactamente un presupuesto adoptado."
  }

  assert {
    condition = (
      aws_budgets_budget.monthly_cost[0].name == "My Monthly Cost Budget" &&
      aws_budgets_budget.monthly_cost[0].limit_amount == "25.0" &&
      aws_budgets_budget.monthly_cost[0].limit_unit == "USD" &&
      aws_budgets_budget.monthly_cost[0].time_unit == "MONTHLY"
    )
    error_message = "El presupuesto debe copiar el real de AA-01: 25 USD mensuales."
  }

  assert {
    condition = toset([
      for n in aws_budgets_budget.monthly_cost[0].notification :
      "${n.notification_type}:${n.comparison_operator}:${n.threshold}:${n.threshold_type}"
      ]) == toset([
      "ACTUAL:GREATER_THAN:85:PERCENTAGE",
      "ACTUAL:GREATER_THAN:100:PERCENTAGE",
      "FORECASTED:GREATER_THAN:100:PERCENTAGE",
    ])
    error_message = "Los avisos deben ser los reales: real > 85 %, real > 100 % y pronóstico > 100 %."
  }

  assert {
    condition     = can(regex("(?s)resource \"aws_budgets_budget\" \"monthly_cost\".*lifecycle[[:space:]]*[{][[:space:]]*prevent_destroy[[:space:]]*=[[:space:]]*true", file("${path.module}/budgets.tf")))
    error_message = "El presupuesto debe tener prevent_destroy = true."
  }

  assert {
    condition     = can(regex("(?s)import[[:space:]]*[{][[:space:]]*for_each[[:space:]]*=[[:space:]]*local[.]manage_account_budgets[[:space:]]*&&[[:space:]]*var[.]adopt_account_budget[[:space:]]*[?][[:space:]]*[{][^}]*[}][[:space:]]*:[[:space:]]*[{][}]", file("${path.module}/budgets.tf")))
    error_message = "El import debe usar for_each condicionado a prod (BAJA-2)."
  }
}

run "correos_sensibles" {
  command = plan

  assert {
    condition     = issensitive(var.budget_notification_emails)
    error_message = "budget_notification_emails debe ser sensible."
  }
}

run "correo_mal_formado_falla" {
  command = plan

  variables {
    budget_notification_emails = ["no-es-un-correo"]
  }

  expect_failures = [var.budget_notification_emails]
}

run "prod_sin_correos_falla" {
  command = plan

  variables {
    environment                = "prod"
    budget_notification_emails = []
  }

  expect_failures = [aws_budgets_budget.monthly_cost]
}

run "valores_por_defecto" {
  command = plan

  assert {
    condition     = var.domain_name == null && var.probe_interval_minutes == 1
    error_message = "domain_name admite null por defecto y la sonda corre cada minuto (06 §10)."
  }
}
