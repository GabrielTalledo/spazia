#!/bin/sh
# Fija las contraseñas de spazia_owner y spazia_app desde el entorno de la Compose (SPEC-006 R37); nunca viven en el repositorio.
# Se ejecuta tras 01-bootstrap.sql (montado desde backend/src/main/resources/db/bootstrap/) al crear el volumen.
set -eu
if [ -z "${SPAZIA_OWNER_PASSWORD:-}" ] || [ -z "${SPAZIA_APP_PASSWORD:-}" ]; then
  echo "02-passwords: SPAZIA_OWNER_PASSWORD o SPAZIA_APP_PASSWORD sin definir; los roles no podrán iniciar sesión por red" >&2
  exit 0
fi
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
  -v owner_pw="$SPAZIA_OWNER_PASSWORD" -v app_pw="$SPAZIA_APP_PASSWORD" <<'SQL'
ALTER ROLE spazia_owner PASSWORD :'owner_pw';
ALTER ROLE spazia_app PASSWORD :'app_pw';
SQL
