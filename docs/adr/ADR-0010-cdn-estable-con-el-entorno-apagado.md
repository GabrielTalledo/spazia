---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: dev-infra, seguridad
informed: tesista
---

# ADR-0010 · CDN estable con el entorno apagado

Registra por qué la distribución de la CDN deja de destruirse con `power_on = false`. Cambia la conducta de la ADR-0006 (la CDN se retiraba con el entorno) y no cambia ningún D-## ni criterio; se presenta como DPR-014.

## 1. Contexto

Con la CDN efímera, su dominio `*.cloudfront.net` cambiaba en cada ventana. Eso obliga a editar el `redirect_uri` del ingreso con Google (AA-05) y la URL del código QR (FE-41) en cada encendido. AA-04 (dominio propio) no está disponible.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Mantener la CDN efímera y actualizar el `redirect_uri` en cada ventana | Sin cambios | Intervención manual y un QR que se invalida |
| B | CDN persistente en `environment` con `cdn_persistent = true`; con el núcleo apagado `/api/*` y `/auth/*` responden 503 desde una función de la CDN | Dominio estable; costo inactivo ≈ 0 (pago por uso, ESTIMADO); el WAF sigue atado a `power_on` | Una función más; el 503 viene del borde |
| C | Mover la CDN al conjunto `persistent` | Ciclo de vida explícito | El origen (IP elástica) vive en `environment`: obliga a pasar su dominio entre conjuntos |

## 3. Decisión

Se elige **B**.

1. `environment` crea la distribución si `power_on` o `cdn_persistent`; prod la declara en `true` (`-var=cdn_persistent=true` en la CI). El valor por defecto es `false`, así el entorno efímero de ensayo (CP-32) no deja nada encendido.
2. Con el núcleo apagado, los comportamientos de `/api/*`, `/auth/*` y `/api/v1/stream` apuntan al origen de la web y una función `viewer-request` responde 503 (`application/problem+json` en `/api/`, página breve en el resto) con `Retry-After` y sin caché. El origen del núcleo y su cabecera secreta solo existen con el núcleo encendido.
3. La desviación respecto al plan («página desde el depósito web»): la respuesta va en la propia función porque dos funciones (petición y respuesta) o un objeto en el depósito, que el despliegue de la web podría borrar con `--delete`, son más frágiles. Revertir es cambiar el cuerpo de la función por una redirección a un objeto del depósito.
4. El estado del entorno (`/tesis-spazia/prod/environment/state`) sigue siendo la fuente de la sonda: `power_on` describe el núcleo, `cdn_domain` y `distribution_id` existen también apagado, de modo que la publicación de la web puede invalidar la CDN sin ventana.
5. Los depósitos de fotos usan la misma distribución (`/media/*`, ADR-0013).

## 4. Consecuencias

- **Buenas.** `redirect_uri` y URL del QR estables sin AA-04; la web se publica con el entorno apagado.
- **Malas.** Con el entorno apagado la CDN sigue expuesta (solo sirve la web estática y 503); el WAF no la protege. Con `power_on = false` la ficha de costo es un pago por uso mínimo.
- **Obligaciones.** Pruebas `tofu test` de modo persistente; `-var=cdn_persistent=true` en el plan de la CI de prod; la primera aplicación cambia el dominio una sola vez (hay que registrar el nuevo `redirect_uri` en AA-05).

## 5. Mejor argumento en contra

«Mantener una CDN con el entorno apagado expone una superficie sin necesidad». Respuesta: solo sirve archivos estáticos públicos y un 503 generado en el borde, sin origen detrás; el origen del núcleo (y su cabecera secreta) no existe mientras está apagado.

## 6. Condición de cambio

Reabrir si el costo inactivo medido supera 1 USD/mes, si AA-04 entrega dominio propio (se pasaría a un registro DNS estable) o si Google rechaza el subdominio de `cloudfront.net` en AA-05 [NO VERIFICADO].

## 7. Verificación

- `tofu test` en `infra/tofu/environment`: con `power_on = false` y `cdn_persistent = true` existen la distribución y la función, no hay origen `core`, EIP, ASG ni WAF.
- Tras el `apply` (con `aws`): `curl -s -o /dev/null -w '%{http_code}' https://<dominio>/api/v1/health` devuelve 503 apagado y 200 encendido [NO VERIFICADO hasta la aplicación].
