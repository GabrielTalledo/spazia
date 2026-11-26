# Carga de los secretos de identidad

Cuándo: antes del primer ingreso OIDC en un entorno, y al rotar el secreto del cliente OAuth. Quién: el tesista (el secreto nunca se pega en el chat, en el código ni en un archivo versionado). Requisitos: `aws` con permiso de escritura en el parámetro, y el valor copiado del panel de credenciales OAuth de Google (cliente web de Spazia).

## 1. Cliente OAuth (`SPAZIA_OIDC_CLIENT_SECRET`)
El identificador público del cliente está en `application.yml`; el secreto no. Cárgalo como parámetro cifrado, leyendo el valor sin eco:

```sh
read -rs OIDC_SECRET            # pega el valor y pulsa Enter; no se muestra
aws ssm put-parameter --name /tesis-spazia/<entorno>/identity/oidc-client-secret \
  --type SecureString --overwrite --value "$OIDC_SECRET" >/dev/null
unset OIDC_SECRET
```
En PowerShell: `$s = Read-Host -AsSecureString` y convertirlo solo dentro de la llamada. El servicio lo recibe como variable `SPAZIA_OIDC_CLIENT_SECRET` desde el parámetro (referencia `valueFrom` en la definición del servicio; sin copiarlo a la IaC).

## 2. Claves de cifrado y firma
`SPAZIA_TOTP_KEY` (cifrado del factor, 32 bytes en base64) y `SPAZIA_STATE_KEY` (firma de la cookie del flujo, ≥ 32 bytes en base64). Genéralas sin mostrarlas y cárgalas igual que arriba:

```sh
openssl rand -base64 32 | tr -d '\n' | aws ssm put-parameter --name /tesis-spazia/<entorno>/identity/totp-key \
  --type SecureString --overwrite --value file:///dev/stdin >/dev/null
```
Cambiar `TOTP_KEY` invalida los factores existentes: los administradores deben volver a inscribirse.

## 3. Comprobación
`aws ssm get-parameter --name <nombre> --query Parameter.Type` debe responder `SecureString` (no uses `--with-decryption`). Tras el despliegue, `GET /auth/login` responde 302 hacia Google y un ingreso de prueba llega a `/api/v1/me` con 200.

## 4. Deshacer
Rotar: repetir el paso 1 con el secreto nuevo (revocar el anterior en Google) y reiniciar el servicio. Retirar: `aws ssm delete-parameter --name <nombre>`; sin secreto, `/auth/callback` falla de forma cerrada (403).

Estado: escrito (LOTE-F2-03); comandos de nube [NO VERIFICADO] (sin ejecución real).
