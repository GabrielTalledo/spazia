#!/bin/sh
# Publica la imagen del nucleo en ECR por digest y mueve los parametros current/previous
# (SPEC-007 R27, R28). Con el entorno encendido, lanza el reemplazo de la instancia.
# Entorno: ECR_REPO, ENVIRONMENT (prod), IMAGE_MAX_MB (200), AWS_REGION.
set -eu
env_name="${ENVIRONMENT:-prod}"
max_mb="${IMAGE_MAX_MB:-200}"
prefix="/tesis-spazia/${env_name}"
account=$(aws sts get-caller-identity --query Account --output text)
registry="${account}.dkr.ecr.${AWS_REGION}.amazonaws.com"
tag="${GITHUB_SHA:-local}"

if [ ! -f backend/Dockerfile ]; then
  echo "Falta backend/Dockerfile: el despliegue del nucleo espera a su lote (SPEC-007 R27)." >&2
  exit 3
fi

aws ecr get-login-password --region "${AWS_REGION}" | docker login --username AWS --password-stdin "${registry}"
docker buildx build --platform linux/arm64 --sbom=true --provenance=true --build-context contracts=contracts \
  --tag "${registry}/${ECR_REPO}:${tag}" --push --metadata-file build-meta.json backend

digest=$(jq -r '."containerimage.digest"' build-meta.json)
size=$(aws ecr describe-images --repository-name "${ECR_REPO}" --image-ids imageDigest="${digest}" \
  --query 'imageDetails[0].imageSizeInBytes' --output text)
if [ "$((size / 1048576))" -gt "${max_mb}" ]; then
  echo "La imagen pesa $((size / 1048576)) MB y supera el presupuesto de ${max_mb} MB (OC-05)." >&2
  exit 4
fi

# El parámetro guarda solo el resumen (sha256:...); la instancia antepone el repositorio.
ref="${digest}"
current=$(aws ssm get-parameter --name "${prefix}/core/image/current" --query Parameter.Value --output text 2>/dev/null || echo "")
if [ -n "${current}" ] && [ "${current}" != "${ref}" ]; then
  aws ssm put-parameter --name "${prefix}/core/image/previous" --type String --overwrite --value "${current}"
fi
aws ssm put-parameter --name "${prefix}/core/image/current" --type String --overwrite --value "${ref}"
echo "Imagen publicada: ${digest}"

state=$(aws ssm get-parameter --name "${prefix}/environment/state" --query Parameter.Value --output text 2>/dev/null || echo '{}')
if [ "$(echo "${state}" | jq -r '.power_on // false')" = "true" ]; then
  asg=$(echo "${state}" | jq -r '.asg_name')
  aws autoscaling start-instance-refresh --auto-scaling-group-name "${asg}" \
    --preferences '{"MinHealthyPercentage":0,"InstanceWarmup":300}'
else
  echo "Entorno apagado: la imagen se usara al abrir la ventana."
fi
