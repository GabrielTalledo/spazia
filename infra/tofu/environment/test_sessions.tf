# Documento de órdenes para sesiones de prueba (ADR-0011, SD-11). Lanza la imagen del núcleo en
# modo comando, sin web, en la instancia que ya corre: reutiliza el archivo de entorno del
# núcleo (en memoria) y nunca imprime tokens; el comando los deja en archivos 600 de un directorio temporal que la orden sube a parámetros cifrados
# bajo /test-sessions/ y borra; el comando registra cada emisión en audit_log. Solo existe con el núcleo encendido.

resource "aws_ssm_document" "issue_test_sessions" {
  count = local.core_on ? 1 : 0

  name            = "${local.name_prefix}-issue-test-sessions"
  document_type   = "Command"
  document_format = "YAML"

  content = yamlencode({
    schemaVersion = "2.2"
    description   = "Crea sesiones de prueba por rol, de 2 horas como máximo, y las guarda como parámetros cifrados."
    parameters = {
      roles = {
        type           = "String"
        description    = "Roles separados por coma"
        default        = "user,operator,admin"
        allowedPattern = "^[a-z]+(,[a-z]+)*$"
      }
      # Con adminOnly=true solo se publica el parámetro del administrador; los otros tokens se descartan sin salir del directorio temporal.
      adminOnly = {
        type          = "String"
        description   = "true publica solo la sesión del administrador"
        default       = "false"
        allowedValues = ["true", "false"]
      }
    }
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "issueTestSessions"
      inputs = {
        timeoutSeconds = "300"
        runCommand = [
          "set -euo pipefail",
          ". /etc/spazia/core.conf",
          "DIGEST=$(aws ssm get-parameter --name \"$PARAMETER_PATH/core/image/current\" --query Parameter.Value --output text)",
          "OUT=$(mktemp -d /run/spazia/ts.XXXXXX); chmod 1777 \"$OUT\"; trap 'rm -rf \"$OUT\"' EXIT",
          # Con RDS, SPAZIA_DB_URL exige la CA montada como en el núcleo (verify-full); sin ella Flyway no conecta.
          "CA=(); if [ -f /etc/spazia/rds-ca.pem ]; then CA=(--volume /etc/spazia/rds-ca.pem:/etc/spazia/rds-ca.pem:ro); fi",
          # El registro del comando va a stdout y no lleva tokens; si falla, solo sus causas pasan a stderr.
          "docker run --rm --network host --memory 512m --memory-swap 512m --env-file /run/spazia/core.env \"$${CA[@]}\" -e SPAZIA_ISSUE_TEST_SESSIONS=true -e SPAZIA_TEST_SESSIONS_DIR=/out -e SPRING_MAIN_WEB_APPLICATION_TYPE=none -e SPAZIA_INGEST_QUEUE_URL= -e SPAZIA_DEVICES_SWEEPS_ENABLED=false -e SERVER_PORT=0 --volume \"$OUT\":/out \"$REPOSITORY_URL@$DIGEST\" >\"$OUT/run.log\" 2>&1 || { grep -oE '(Caused by|Unable to|No qualifying bean|APPLICATION FAILED)[^\\\\\"]{0,240}' \"$OUT/run.log\" | sort -u | head -n 20 >&2; exit 1; }",
          "ROLES='{{ roles }}'; if [ '{{ adminOnly }}' = true ]; then ROLES=admin; fi",
          "for ROLE in $(echo \"$ROLES\" | tr ',' ' '); do aws ssm put-parameter --name \"$PARAMETER_PATH/test-sessions/$ROLE\" --type SecureString --overwrite --value \"file://$OUT/$ROLE.json\" >/dev/null; done",
        ]
      }
    }]
  })

  tags = { Name = "${local.name_prefix}-issue-test-sessions" }
}
