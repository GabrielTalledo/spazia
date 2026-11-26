# Documento de órdenes para sesiones de prueba (ADR-0011, SD-11). Lanza la imagen del núcleo en
# modo comando, sin web, en la instancia que ya corre: reutiliza el archivo de entorno del
# núcleo (en memoria) y nunca imprime tokens; el comando los escribe solo en parámetros cifrados
# bajo /test-sessions/ y registra cada emisión en audit_log. Solo existe con el núcleo encendido.

resource "aws_ssm_document" "issue_test_sessions" {
  count = local.core_on ? 1 : 0

  name            = "${local.name_prefix}-issue-test-sessions"
  document_type   = "Command"
  document_format = "YAML"

  content = yamlencode({
    schemaVersion = "2.2"
    description   = "Emite sesiones de prueba por rol (<= 2 h) en parametros cifrados (ADR-0011)."
    parameters = {
      roles = {
        type           = "String"
        description    = "Roles separados por coma"
        default        = "user,operator,admin"
        allowedPattern = "^[a-z]+(,[a-z]+)*$"
      }
    }
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "issueTestSessions"
      inputs = {
        timeoutSeconds = "120"
        runCommand = [
          "set -euo pipefail",
          ". /etc/spazia/core.conf",
          "DIGEST=$(aws ssm get-parameter --name \"$PARAMETER_PATH/core/image/current\" --query Parameter.Value --output text)",
          "docker run --rm --network host --memory 512m --memory-swap 512m --env-file /run/spazia/core.env -e SPAZIA_COMMAND=issue-test-sessions -e SPAZIA_TEST_SESSION_ROLES='{{ roles }}' -e SPRING_MAIN_WEB_APPLICATION_TYPE=none -e SERVER_PORT=0 \"$REPOSITORY_URL@$DIGEST\" >/dev/null",
        ]
      }
    }]
  })

  tags = { Name = "${local.name_prefix}-issue-test-sessions" }
}
