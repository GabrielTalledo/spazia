#!/bin/sh
# Sube la web al deposito con Cache-Control por tipo y, si la CDN existe, invalida solo
# lo que no lleva huella en el nombre (SPEC-007 R29). Entorno: ENVIRONMENT, AWS_REGION.
set -eu
env_name="${ENVIRONMENT:-prod}"
bucket="tesis-spazia-${env_name}-web"
dist="${1:-frontend/dist}"

aws s3 sync "${dist}" "s3://${bucket}" --delete --exclude "*.html" --exclude "assets/*" \
  --cache-control "public, max-age=3600"
aws s3 sync "${dist}/assets" "s3://${bucket}/assets" --delete \
  --cache-control "public, max-age=31536000, immutable"
for f in $(cd "${dist}" && find . -name '*.html' | sed 's|^\./||'); do
  aws s3 cp "${dist}/${f}" "s3://${bucket}/${f}" --content-type "text/html; charset=utf-8" \
    --cache-control "no-cache"
done

state=$(aws ssm get-parameter --name "/tesis-spazia/${env_name}/environment/state" --query Parameter.Value --output text 2>/dev/null || echo '{}')
id=$(echo "${state}" | jq -r '.distribution_id // empty')
if [ -n "${id}" ]; then
  aws cloudfront create-invalidation --distribution-id "${id}" --paths "/index.html" "/" "/*.json" "/*.ico"
else
  echo "Sin CDN (entorno apagado): sin invalidacion."
fi
