# Instalación del agente en el nodo

Procedimiento para dejar el agente `spazia_node` como servicio en un nodo con Raspberry Pi OS basado en Debian 13
(D-06 L818, 03 §8 L2135, AA-10). El guion es idempotente: puede repetirse sin efectos y su última línea dice
`cambios: N`.

## Requisitos
- Nodo con Raspberry Pi OS de 64 bits (Debian 13, Python 3.13, systemd 257) y acceso de administrador.
- Copia del directorio `edge/` del repositorio en el nodo (por ejemplo, en `/root/edge`).
- Certificado, clave privada y CA raíz del *Thing* del nodo, entregados por el aprovisionamiento (LOTE-F1-08, R36).
  Nunca se versionan ni se pegan en el chat; se copian al nodo por un medio local.

## Pasos
1. Instalar con el certificado propio (las rutas de origen son locales del nodo):
   ```sh
   cd /root/edge
   SPAZIA_DEVICE_PEM_CRT=/media/usb/device.pem.crt \
   SPAZIA_PRIVATE_PEM_KEY=/media/usb/private.pem.key \
   SPAZIA_AMAZONROOTCA1_PEM=/media/usb/AmazonRootCA1.pem \
   sh deploy/install.sh
   ```
   Sin esas variables el guion no copia certificados, pero sí corrige el dueño y el modo de los que ya existan.
2. Editar `/etc/spazia-node/node.json` (se crea desde `deploy/node.example.json` y nunca se sobrescribe):
   `thing_name`, `endpoint` (ATS de IoT Core), `env`, controladores (`real` o `simulated` por interfaz) y `mount`
   (ubicación y distancia del cabezal y de la cámara, que el agente reporta en el *Shadow*).
3. Iniciar: `systemctl start spazia-node`.

## Qué deja el guion
| Elemento | Resultado |
|---|---|
| Usuario | `spazia`, de sistema, sin intérprete (`/usr/sbin/nologin`); grupos `i2c`, `gpio` y `video` si existen |
| Código | `/opt/spazia-node/venv` con `requirements.txt` (`--require-hashes`) y el paquete; se reinstala solo si cambia |
| Configuración | `/etc/spazia-node` (root:spazia 0750); `node.json` 0640 |
| Certificados | `/etc/spazia-node/certs` (spazia 0700); archivos 0600; solo el agente los lee |
| Datos | `/var/lib/spazia-node` (spazia 0700): cola SQLite, registro de órdenes y configuración aplicada |
| Unidad | `spazia-node.service`: `Type=notify`, `WatchdogSec=60`, `Restart=on-failure` con retardo creciente, `CPUQuota=40%`, `MemoryHigh=150M`, `MemoryMax=200M`, sistema de archivos de solo lectura salvo los datos |
| Cortafuegos | `/etc/nftables.d/spazia-node.nft`: descarta toda entrada no pedida; el nodo no escucha en ningún puerto |
| Hora | `systemd-timesyncd` y `systemd-time-wait-sync`: `time-sync.target` espera la sincronización y el agente no conecta sin hora válida (SD-05) |

Los límites de la unidad siguen RNF-15 (10 % de CPU del equipo, 150 MB de RSS) [SUPUESTO hasta PV-09].

## Comprobación final
- `systemctl status spazia-node`: `active (running)`; `systemd-analyze verify /etc/systemd/system/spazia-node.service` sin errores.
- `ss -lntup` no muestra procesos del usuario `spazia` a la escucha.
- `stat -c '%U %a' /etc/spazia-node/certs/*`: `spazia 600`.
- En la consola del administrador, el nodo aparece en línea y su latido trae `queue_depth`, `rssi_dbm` y la versión del agente.
- Segunda corrida del guion: `cambios: 0`.

Ensayo sin equipo (AA-10): `docker run --rm -v "$PWD:/mnt/edge:ro" debian:trixie sh /mnt/edge/deploy/test-install.sh`
desde `edge/` corre el guion dos veces, exige `cambios: 0` en la segunda y verifica la unidad.

## Cómo deshacer
```sh
systemctl disable --now spazia-node
rm /etc/systemd/system/spazia-node.service /etc/nftables.d/spazia-node.nft
systemctl daemon-reload && nft delete table inet spazia_node
rm -r /opt/spazia-node        # conserva /etc/spazia-node y /var/lib/spazia-node si se reinstalará
```
Para retirar el nodo por completo, borrar también `/etc/spazia-node`, `/var/lib/spazia-node` y el usuario `spazia`,
y revocar el certificado del *Thing* en IoT Core.
