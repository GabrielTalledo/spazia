# Presupuesto de la cuenta (RNF-11, SPEC-003 R31, DLT-020). Lo creó el tesista en
# AA-01 y esta raíz lo adopta con import: la configuración copia lo real para que
# el plan no cambie nada (el límite de permisos solo admite budgets:View*).
# Es de la cuenta, no del entorno: solo prod lo gestiona; test no lo duplica.

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

locals {
  manage_account_budgets = var.environment == "prod"
  account_budget_name    = "My Monthly Cost Budget"

  # Avisos reales de AA-01 (AA-19 (d): se conservan tal cual).
  budget_notifications = [
    { type = "ACTUAL", threshold = 85 },
    { type = "ACTUAL", threshold = 100 },
    { type = "FORECASTED", threshold = 100 },
  ]
}

# OpenTofu no admite count en import (BAJA-2): el mapa vacío fuera de prod no
# importa nada. El ID se deriva de la identidad para no escribir la cuenta.
import {
  for_each = local.manage_account_budgets && var.adopt_account_budget ? { monthly_cost = 0 } : {}
  to       = aws_budgets_budget.monthly_cost[each.value]
  id       = "${data.aws_caller_identity.current.account_id}:${local.account_budget_name}"
}

resource "aws_budgets_budget" "monthly_cost" {
  count = local.manage_account_budgets ? 1 : 0

  name              = local.account_budget_name
  budget_type       = "COST"
  limit_amount      = "25.0"
  limit_unit        = "USD"
  time_unit         = "MONTHLY"
  time_period_start = "2026-11-01_00:00"
  time_period_end   = "2087-06-15_00:00"
  metrics           = ["UnblendedCost"]
  billing_view_arn  = "arn:${data.aws_partition.current.partition}:billing::${data.aws_caller_identity.current.account_id}:billingview/primary"

  # Excluye créditos y reembolsos, como la plantilla de la consola.
  filter_expression {
    not {
      dimensions {
        key    = "RECORD_TYPE"
        values = ["Credit", "Refund"]
      }
    }
  }

  dynamic "notification" {
    for_each = local.budget_notifications
    content {
      notification_type          = notification.value.type
      comparison_operator        = "GREATER_THAN"
      threshold                  = notification.value.threshold
      threshold_type             = "PERCENTAGE"
      subscriber_email_addresses = var.budget_notification_emails
    }
  }

  lifecycle {
    prevent_destroy = true
    # Las etiquetas por defecto exigirían budgets:TagResource, fuera del límite.
    ignore_changes = [tags, tags_all]

    precondition {
      condition     = length(var.budget_notification_emails) > 0
      error_message = "En prod, budget_notification_emails debe tener al menos un correo (prod.secret.tfvars)."
    }
  }
}
