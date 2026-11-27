set -euo pipefail
# Volcado lógico de la base (DLT-008, SD-09): pg_dump -Fc con el cliente de la versión del servidor, subido cifrado
# (SSE) al depósito versionado de respaldos. Diario en daily/; los domingos (UTC) se copia a weekly/. Sin secretos en pantalla.
# Se excluyen los datos de las tablas de cron: tienen RLS y el dueño no puede leerlos (pg_dump fallaba); su definición sí va.
. /etc/spazia/core.conf
export AWS_DEFAULT_REGION="$REGION"
BUCKET='{{ bucket }}'
IMAGE='{{ pgImage }}'
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
KEY="daily/spazia-$STAMP.dump"
metric() { aws cloudwatch put-metric-data --namespace Spazia/Core --metric-name "$1" --value "$2" --unit "$3" || true; }
if [ -z "$DB_HOST" ]; then echo "db-backup: sin base administrada, nada que respaldar"; exit 0; fi
install -d -m 700 /run/spazia
WORK=$(mktemp -d /run/spazia/bk.XXXXXX)
# Un fallo deja su marca en status/ (la lee la vista del respaldo, FE-97) y la métrica que dispara la alarma.
failed() { metric BackupFailure 1 Count; printf '{"at":"%s","rc":%s}\n' "$(date -u +%FT%TZ)" "$1" | aws s3 cp - "s3://$BUCKET/status/last-failure.json" --sse AES256 --only-show-errors || true; echo "db-backup: fallo ($1)" >&2; }
trap 'rc=$?; rm -rf "$WORK"; if [ "$rc" -ne 0 ]; then failed "$rc"; fi' EXIT
umask 077
PW=$(aws ssm get-parameter --name "$PARAMETER_PATH/db/owner-password" --with-decryption --query Parameter.Value --output text)
printf '%s:%s:%s:%s:%s\n' "$DB_HOST" "$DB_PORT" "$DB_NAME" spazia_owner "$(printf '%s' "$PW" | sed -e 's/\\/\\\\/g' -e 's/:/\\:/g')" > "$WORK/pgpass"
PW=""
chmod 600 "$WORK/pgpass"
PGRUN=(docker run --rm --user 0:0 --network host -e PGPASSFILE=/work/pgpass -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/etc/spazia/rds-ca.pem --volume "$WORK":/work --volume /etc/spazia/rds-ca.pem:/etc/spazia/rds-ca.pem:ro "$IMAGE")
START=$(date +%s)
"${PGRUN[@]}" pg_dump --format=custom --no-password --host "$DB_HOST" --port "$DB_PORT" --username spazia_owner --dbname "$DB_NAME" --exclude-table-data='cron.*' --file /work/dump
"${PGRUN[@]}" pg_restore --list /work/dump > /dev/null
SIZE=$(stat -c %s "$WORK/dump")
SUM=$(sha256sum "$WORK/dump" | cut -d' ' -f1)
aws s3 cp "$WORK/dump" "s3://$BUCKET/$KEY" --sse AES256 --only-show-errors --metadata "sha256=$SUM,source=pg_dump"
if [ "$(date -u +%u)" = 7 ]; then
  aws s3 cp "s3://$BUCKET/$KEY" "s3://$BUCKET/weekly/spazia-$STAMP.dump" --sse AES256 --metadata-directive COPY --only-show-errors
  echo "db-backup: copia semanal weekly/spazia-$STAMP.dump"
fi
metric BackupSuccess 1 Count
metric BackupSizeBytes "$SIZE" Bytes
echo "db-backup: $KEY bytes=$SIZE sha256=$SUM segundos=$(( $(date +%s) - START ))"
