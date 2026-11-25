# Filtrado de la CDN (SPEC-007 R22; D-13, RS-09): las 5 reglas de local.waf_rules. Solo con
# waf_enabled, que cuesta 10,13 USD/mes [CALCULADO, 06 §10] y exige el «sí» del tesista.
# El alcance CLOUDFRONT existe solo en us-east-1 (D-12). La regla «reserve» es la lista de
# reputación de IP de AWS [SUPUESTO: D-13 reserva la quinta sin fijar su contenido].

locals {
  managed_rule_groups = {
    "common-protections" = "AWSManagedRulesCommonRuleSet"
    "known-bad-inputs"   = "AWSManagedRulesKnownBadInputsRuleSet"
    "reserve"            = "AWSManagedRulesAmazonIpReputationList"
  }
  waf_strict_prefixes = [for p in local.waf_strict_paths : trimsuffix(p, "*")]
}

resource "aws_wafv2_web_acl" "this" {
  provider = aws.us_east_1
  count    = local.waf_enabled ? 1 : 0

  name  = local.names.waf
  scope = "CLOUDFRONT"

  default_action {
    allow {}
  }

  dynamic "rule" {
    for_each = [for r in local.waf_rules : r if contains(keys(local.managed_rule_groups), r.name)]
    content {
      name     = rule.value.name
      priority = rule.value.priority

      override_action {
        none {}
      }

      statement {
        managed_rule_group_statement {
          name        = local.managed_rule_groups[rule.value.name]
          vendor_name = "AWS"
        }
      }

      visibility_config {
        cloudwatch_metrics_enabled = true
        metric_name                = "${local.names.waf}-${rule.value.name}"
        sampled_requests_enabled   = true
      }
    }
  }

  rule {
    name     = "rate-general"
    priority = 30

    action {
      block {}
    }

    statement {
      rate_based_statement {
        limit              = var.waf_rate_limit_general
        aggregate_key_type = "IP"
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.names.waf}-rate-general"
      sampled_requests_enabled   = true
    }
  }

  rule {
    name     = "rate-strict-auth-public"
    priority = 40

    action {
      block {}
    }

    statement {
      rate_based_statement {
        limit              = var.waf_rate_limit_strict
        aggregate_key_type = "IP"

        scope_down_statement {
          or_statement {
            dynamic "statement" {
              for_each = local.waf_strict_prefixes
              content {
                byte_match_statement {
                  search_string         = statement.value
                  positional_constraint = "STARTS_WITH"

                  field_to_match {
                    uri_path {}
                  }

                  text_transformation {
                    priority = 0
                    type     = "NONE"
                  }
                }
              }
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.names.waf}-rate-strict"
      sampled_requests_enabled   = true
    }
  }

  visibility_config {
    cloudwatch_metrics_enabled = true
    metric_name                = local.names.waf
    sampled_requests_enabled   = true
  }
}
