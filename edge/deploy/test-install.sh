#!/bin/sh
# Ensayo del guion en un contenedor Debian 13 sin hardware (AA-10): dos corridas, la segunda sin cambios, y
# `systemd-analyze verify` de la unidad. Uso: docker run --rm -v "$PWD:/mnt/edge:ro" debian:trixie sh /mnt/edge/deploy/test-install.sh
set -eu
apt-get update -qq >/dev/null
DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends \
	systemd python3 python3-venv nftables systemd-timesyncd ca-certificates >/dev/null
cp -r /mnt/edge /src
sh /src/deploy/install.sh > /tmp/first.log
sh /src/deploy/install.sh > /tmp/second.log
echo "primera corrida: $(tail -n 1 /tmp/first.log)"
echo "segunda corrida: $(tail -n 1 /tmp/second.log)"
[ "$(tail -n 1 /tmp/second.log)" = "cambios: 0" ] || { cat /tmp/second.log; exit 1; }
systemd-analyze verify /etc/systemd/system/spazia-node.service && echo "systemd-analyze verify: sin errores"
stat -c '%U %a %n' /etc/spazia-node /etc/spazia-node/certs /var/lib/spazia-node /etc/spazia-node/node.json
getent passwd spazia | cut -d: -f7
/opt/spazia-node/venv/bin/python -c "import spazia_node.service, spazia_node.transport.aws_iot" && echo "agente importable con el SDK"
