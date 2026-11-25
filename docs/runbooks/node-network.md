# Red del nodo: perfil de respaldo y paso a 443

Procedimiento para dejar el enlace del nodo según D-28 L1615, RS-03, RG-01 y RG-11: Wi-Fi del campus como enlace
principal, un segundo perfil Wi-Fi hacia un punto de acceso móvil propio como respaldo y MQTT por 443 con ALPN cuando
el 8883 está bloqueado.

## 1. Criterio del enlace
- RSSI ≥ −70 dBm y pérdida ≤ 1 % durante 24 h en el punto de instalación; se verifica en PV-01 [POR MEDIR].
- Presupuesto de enlace de 03 D-28 [CALCULADO]: con un punto de acceso interior de 20 dBm a 10–30 m, nivel recibido de
  −38 a −48 dBm, es decir, de 22 a 32 dB de margen frente a −70 dBm. La distancia real y PV-01 sustituyen el cálculo.
- Medición en el nodo: `iw dev wlan0 link` (campo `signal`) o `nmcli -f IN-USE,SSID,SIGNAL device wifi`. El agente
  envía `rssi_dbm` y `link_type` en cada latido, así que la consola muestra la serie sin entrar al nodo.

## 2. Perfiles Wi-Fi (NetworkManager)
Cada perfil usa la credencial propia del dispositivo y la clave única del punto de acceso; `--ask` evita que la clave
quede en el historial y nunca se versiona.

```sh
nmcli --ask connection add type wifi ifname wlan0 con-name campus ssid "<red del campus>" \
  wifi-sec.key-mgmt wpa-psk connection.autoconnect-priority 20
nmcli --ask connection add type wifi ifname wlan0 con-name respaldo ssid "<punto de acceso móvil>" \
  wifi-sec.key-mgmt wpa-psk connection.autoconnect-priority 10
```
Si la red del campus usa 802.1X, se cambia `wifi-sec.key-mgmt` por `wpa-eap` con la identidad propia del dispositivo.
NetworkManager prefiere el perfil de mayor prioridad y pasa al respaldo cuando el principal no está disponible.

Comprobación: `nmcli connection show` lista ambos perfiles; al apagar el punto de acceso del campus, `nmcli -t -f NAME
connection show --active` pasa a `respaldo` y el latido sigue llegando (la cola local cubre el corte, INV-01).

## 3. MQTT por 8883 y por 443 con ALPN
- El agente conecta por 8883 con TLS mutuo. Tras **3 fallas seguidas** pasa a 443 con ALPN `x-amzn-mqtt-ca` (nombre
  del protocolo de IoT Core para MQTT por 443) y, si allí también falla 3 veces, vuelve a 8883; entre intentos espera
  de 1 a 120 s con *jitter* completo (R30, `edge/spazia_node/transport/link.py`).
- No hace falta configurar nada en el nodo: el cortafuegos local solo filtra la entrada y la salida a 443 o 8883
  queda abierta.

Prueba con 8883 bloqueado (en el nodo, temporal):
```sh
nft add table inet prueba_salida
nft add chain inet prueba_salida out '{ type filter hook output priority 0; }'
nft add rule inet prueba_salida out tcp dport 8883 reject
journalctl -u spazia-node -f     # al cuarto intento debe conectar por 443
nft delete table inet prueba_salida
```
El paso a 443 está probado con el doble del transporte; la ejecución contra el extremo real queda [POR MEDIR en D1
con 8883 bloqueado].

## Cómo deshacer
`nmcli connection delete respaldo` retira el perfil de respaldo; la tabla `prueba_salida` se borra como arriba.
