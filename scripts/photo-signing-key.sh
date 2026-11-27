#!/bin/sh
# Genera el par RSA 2048 de las URL firmadas de /media/* (ADR-0013). La privada va directo a un
# SecureString y nunca pasa por la salida; la pública queda en un archivo y en un String no secreto
# que la CI lee para photo_signing_public_key_pem. Uso: sh scripts/photo-signing-key.sh [--rotate]
# Entorno: ENVIRONMENT (prod), AWS_REGION (us-east-1), PUBLIC_KEY_OUT (out/photo-signing-<env>.pub.pem).
set -eu
export MSYS_NO_PATHCONV=1
env_name="${ENVIRONMENT:-prod}"
region="${AWS_REGION:-us-east-1}"
prefix="/tesis-spazia/${env_name}/photos"
private_param="${prefix}/signing-private-key"
public_param="${prefix}/signing-public-key"
public_out="${PUBLIC_KEY_OUT:-out/photo-signing-${env_name}.pub.pem}"
rotate=false
[ "${1:-}" = "--rotate" ] && rotate=true

for tool in openssl aws; do
  command -v "${tool}" >/dev/null 2>&1 || { echo "Falta ${tool}." >&2; exit 2; }
done

if aws ssm describe-parameters --region "${region}" \
  --parameter-filters "Key=Name,Option=Equals,Values=${private_param}" \
  --query 'length(Parameters)' --output text | grep -qx 1; then
  if [ "${rotate}" != true ]; then
    echo "Ya existe ${private_param}; para reemplazarlo usa --rotate (invalida las URL firmadas vigentes)." >&2
    exit 3
  fi
fi

umask 077
work=$(mktemp -d)
chmod 700 "${work}"
key="${work}/private.pem"

# Borrado seguro: sobrescribe con datos aleatorios antes de borrar, aun si el script falla.
wipe() {
  if [ -f "${key}" ]; then
    if command -v shred >/dev/null 2>&1; then
      shred -u -z "${key}"
    else
      size=$(wc -c < "${key}")
      dd if=/dev/urandom of="${key}" bs=1 count="${size}" conv=notrunc 2>/dev/null
      rm -f "${key}"
    fi
  fi
  rm -rf "${work}"
}
trap wipe EXIT INT TERM

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "${key}" 2>/dev/null
mkdir -p "$(dirname "${public_out}")"
openssl pkey -in "${key}" -pubout -out "${public_out}"

# file:// evita que la clave aparezca en los argumentos del proceso; aws.exe necesita la ruta de Windows.
key_uri="${key}"
command -v cygpath >/dev/null 2>&1 && key_uri=$(cygpath -m "${key}")
# Alta con etiquetas (proyecto, entorno, spazia:protected); la API no admite etiquetas al sobrescribir.
if [ "${rotate}" = true ]; then
  mode="--overwrite"
else
  mode="--tags Key=project,Value=tesis-spazia Key=env,Value=${env_name} Key=spazia:protected,Value=true"
fi
aws ssm put-parameter --region "${region}" --name "${private_param}" --type SecureString \
  --value "file://${key_uri}" ${mode} \
  --description "Clave privada de las URL firmadas de /media/* (ADR-0013)" >/dev/null

public_uri="${public_out}"
command -v cygpath >/dev/null 2>&1 && public_uri=$(cygpath -m "${public_out}")
aws ssm put-parameter --region "${region}" --name "${public_param}" --type String \
  --value "file://${public_uri}" ${mode} \
  --description "Clave publica de las URL firmadas de /media/* (ADR-0013); no es secreta" >/dev/null

echo "Par creado: privada en ${private_param} (SecureString), pública en ${public_out} y ${public_param}."
