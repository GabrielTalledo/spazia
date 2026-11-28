#!/bin/sh
# Instalación idempotente del agente en el nodo (D-06 L818, 03 L2135, AA-10): usuario sin privilegios, código en un
# entorno virtual, unidad systemd, cortafuegos, NTP y certificado propio con permisos 0600. Una segunda corrida no
# cambia nada e informa «cambios: 0». Uso (como root, desde edge/): sh deploy/install.sh
set -eu

EDGE_DIR=$(cd "$(dirname "$0")/.." && pwd)
DEPLOY="$EDGE_DIR/deploy"
PREFIX=${SPAZIA_PREFIX:-/opt/spazia-node}
ETC=/etc/spazia-node
DATA=/var/lib/spazia-node
USER_NAME=spazia
UNIT=spazia-node.service
CHANGES=0

changed() { CHANGES=$((CHANGES + 1)); echo "cambio: $1"; }
booted() { [ -d /run/systemd/system ]; }

# Deja `path` con dueño y modo dados; cuenta un cambio solo si difieren.
ensure_mode() {
	path=$1 owner=$2 mode=$3
	if [ "$(stat -c '%U:%G %a' "$path")" != "$owner $mode" ]; then
		chown "$owner" "$path"
		chmod "$mode" "$path"
		changed "permisos $owner $mode en $path"
	fi
}

# Copia `src` a `dst` solo si el contenido cambió, y fija dueño y modo.
install_file() {
	src=$1 dst=$2 owner=$3 mode=$4
	if ! cmp -s "$src" "$dst" 2>/dev/null; then
		install -D -m "$mode" "$src" "$dst"
		changed "archivo $dst"
	fi
	ensure_mode "$dst" "$owner" "$mode"
}

ensure_dir() {
	path=$1 owner=$2 mode=$3
	if [ ! -d "$path" ]; then
		mkdir -p "$path"
		changed "directorio $path"
	fi
	ensure_mode "$path" "$owner" "$mode"
}

enable_unit() {
	if ! systemctl is-enabled --quiet "$1" 2>/dev/null; then
		systemctl enable "$1" >/dev/null 2>&1
		changed "unidad $1 habilitada"
	fi
}

[ "$(id -u)" -eq 0 ] || { echo "Ejecuta este guion como root." >&2; exit 1; }

# 1. Paquetes del sistema (Raspberry Pi OS basado en Debian 13).
missing=""
for pkg in python3-venv nftables systemd-timesyncd; do
	dpkg -s "$pkg" >/dev/null 2>&1 || missing="$missing $pkg"
done
if [ -n "$missing" ]; then
	apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq --no-install-recommends $missing
	changed "paquetes$missing"
fi

# 2. Usuario de servicio sin intérprete de órdenes; grupos de hardware si existen (I²C, GPIO, cámara).
if ! id "$USER_NAME" >/dev/null 2>&1; then
	useradd --system --home-dir "$DATA" --no-create-home --shell /usr/sbin/nologin "$USER_NAME"
	changed "usuario $USER_NAME"
fi
for group in i2c gpio video; do
	if getent group "$group" >/dev/null && ! id -nG "$USER_NAME" | tr ' ' '\n' | grep -qx "$group"; then
		usermod -aG "$group" "$USER_NAME"
		changed "grupo $group"
	fi
done

# 3. Directorios: configuración legible solo por el servicio; certificados y datos solo del servicio.
ensure_dir "$ETC" "root:$USER_NAME" 750
ensure_dir "$ETC/certs" "$USER_NAME:$USER_NAME" 700
ensure_dir "$DATA" "$USER_NAME:$USER_NAME" 700
ensure_dir "$PREFIX" "root:root" 755

# 4. Código: entorno virtual y dependencias con hashes; se reinstala solo si cambian.
stamp="$PREFIX/venv/.spazia-installed"
digest=$(cat "$EDGE_DIR/requirements.txt" "$EDGE_DIR/pyproject.toml" "$EDGE_DIR"/spazia_node/*.py \
	"$EDGE_DIR"/spazia_node/*/*.py | sha256sum | cut -d' ' -f1)
if [ ! -x "$PREFIX/venv/bin/python" ]; then
	python3 -m venv "$PREFIX/venv"
	changed "entorno virtual"
fi
if [ "$(cat "$stamp" 2>/dev/null)" != "$digest" ]; then
	"$PREFIX/venv/bin/python" -m pip install -q --require-hashes --only-binary :all: -r "$EDGE_DIR/requirements.txt"
	# El agente es Python puro: se copia al entorno sin construir paquete, así nada se descarga sin hash.
	site=$("$PREFIX/venv/bin/python" -c 'import sysconfig; print(sysconfig.get_paths()["purelib"])')
	rm -rf "$site/spazia_node"
	cp -R "$EDGE_DIR/spazia_node" "$site/spazia_node"
	find "$site/spazia_node" -name __pycache__ -prune -exec rm -rf {} +
	echo "$digest" > "$stamp"
	changed "agente instalado"
fi

# 5. Configuración local: se crea desde el ejemplo y nunca se sobrescribe.
if [ ! -f "$ETC/node.json" ]; then
	install -m 640 "$DEPLOY/node.example.json" "$ETC/node.json"
	changed "configuración inicial $ETC/node.json"
fi
ensure_mode "$ETC/node.json" "root:$USER_NAME" 640

# 6. Certificado propio del nodo (lo entrega el aprovisionamiento): solo el servicio lo lee (0600).
for name in device.pem.crt private.pem.key AmazonRootCA1.pem; do
	src_var=$(echo "SPAZIA_$name" | tr '.a-z' '_A-Z')
	src=$(eval "echo \${$src_var:-}")
	if [ -n "$src" ]; then
		install_file "$src" "$ETC/certs/$name" "$USER_NAME:$USER_NAME" 600
	elif [ -f "$ETC/certs/$name" ]; then
		ensure_mode "$ETC/certs/$name" "$USER_NAME:$USER_NAME" 600
	fi
done

# 7. Cortafuegos: tabla propia que bloquea toda entrada; nftables la carga al arrancar.
install_file "$DEPLOY/spazia-node.nft" /etc/nftables.d/spazia-node.nft "root:root" 644
include='include "/etc/nftables.d/*.nft"'
if ! grep -qxF "$include" /etc/nftables.conf 2>/dev/null; then
	echo "$include" >> /etc/nftables.conf
	changed "inclusión en /etc/nftables.conf"
fi
enable_unit nftables.service
booted && nft -f /etc/nftables.d/spazia-node.nft

# 8. Hora: NTP con systemd-timesyncd y espera de sincronización antes de time-sync.target (NTP antes de conectar).
enable_unit systemd-timesyncd.service
enable_unit systemd-time-wait-sync.service
booted && timedatectl set-ntp true

# 9. Unidad del agente.
install_file "$DEPLOY/$UNIT" "/etc/systemd/system/$UNIT" "root:root" 644
booted && systemctl daemon-reload
enable_unit "$UNIT"

# 10. Clave pública de firma (SPEC-023): este guion no la trae; solo avisa si el nodo no tiene dónde leerla.
site=$("$PREFIX/venv/bin/python" -c 'import sysconfig; print(sysconfig.get_paths()["purelib"])')
if [ ! -f "$site/spazia_node/signing/model-signing-public.pem" ] &&
	! grep -q '^SPAZIA_SIGNING_PUBLIC_KEY=' "$ETC/agent.env" 2>/dev/null; then
	echo "aviso: sin clave pública de firma (SPAZIA_SIGNING_PUBLIC_KEY en $ETC/agent.env) se rechaza todo despliegue"
fi

echo "cambios: $CHANGES"
