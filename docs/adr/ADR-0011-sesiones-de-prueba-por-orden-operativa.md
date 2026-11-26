---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: seguridad, QA
informed: tesista
---

# ADR-0011 · Sesiones de prueba emitidas por una orden operativa, sin ruta HTTP

Registra cómo se obtienen sesiones por rol para las pruebas de extremo a extremo contra un entorno desplegado sin debilitar la autenticación. Toca SD-11 (DLT-027), D-12, D-13 (acciones sensibles con TOTP vigente), INV-05 (autorización única en el servidor) y el contrato de API 1.5.0 (`UserAdmin.is_test_account`). No cambia el QUÉ: no hace falta delta.

## 1. Contexto

Las pruebas de extremo a extremo por rol (FE-96, CP de interfaz) necesitan sesiones de usuario, operador y administrador en un entorno real. El inicio de sesión es solo por OIDC con proveedor externo (D-12) y las acciones sensibles exigen TOTP vigente. En F1 quedaron 9 funcionalidades `blocked` por esta causa (informe de la compuerta F1). Una puerta HTTP para emitir sesiones sería una superficie de ataque permanente; desactivar el segundo factor en pruebas dejaría sin probar justo lo que más importa.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | No cambiar nada: pruebas solo contra la base local | Cero superficie nueva | Las 9 FE siguen sin verificar en la nube |
| B | Ruta HTTP de administración que emite sesiones de prueba | Simple de usar desde la CI | Superficie expuesta; un fallo de autorización da sesiones reales |
| C | Ejecutar un comando dentro del contenedor en marcha (acceso interactivo al contenedor) | Sin ruta nueva | Exige servicio de contenedores gestionado que el núcleo no usa (corre en EC2) |
| D | Saltar el TOTP cuando la sesión es de prueba | Pruebas más simples | Deja sin probar el TOTP de D-13; bandera peligrosa en producción |
| E | Documento de órdenes de Systems Manager que lanza la imagen del núcleo en modo comando, sin web, y deja los *tokens* en parámetros cifrados | Sin ruta HTTP; reutiliza el agente ya instalado; auditable | Una pieza operativa más que mantener |

## 3. Decisión

Se elige **E**. Un documento de órdenes `tesis-spazia-<env>-issue-test-sessions`, ejecutado en la instancia del núcleo, arranca un contenedor efímero de la misma imagen en modo comando (web desactivada, memoria acotada) que:

1. asegura una cuenta de prueba por rol con emisor `urn:spazia:test-account`, que ningún inicio de sesión OIDC puede presentar; la base lo impone con `ck_app_user_test_account` (`is_test_account = (issuer = 'urn:spazia:test-account')`);
2. emite sesiones con `is_test = true` y vigencia absoluta ≤ 2 h, impuesta por `ck_user_session_test_ttl`;
3. escribe cada *token* solo en el parámetro cifrado `/tesis-spazia/<env>/test-sessions/<role>` (nunca lo imprime); el secreto TOTP del administrador de prueba se guarda igual, y la prueba genera un código real;
4. registra cada emisión en `audit_log`.

La CI lee esos parámetros mediante un rol federado limitado a esa ruta. Cambian: módulo `identity` (comando y columnas), contrato (`UserAdmin.is_test_account`, solo lectura), IaC (documento de órdenes, parámetros y política del rol de la CI).

## 4. Consecuencias

- **Buenas.** Sin superficie HTTP nueva; el TOTP se prueba de verdad; las cuentas de prueba son reconocibles en la consola de usuarios y en la auditoría.
- **Malas.** Hay que mantener el documento de órdenes y la política del rol de la CI; la emisión exige que el núcleo esté encendido (ADR-0006).
- **Obligaciones.** Migración `V202611261000__identity_access_lists.sql`; contrato 1.5.0; `docs/architecture/` (vista de seguridad); página del módulo `identity` en `docs/guide/`; la interfaz muestra «Cuenta de prueba» solo en la consola del administrador.

## 5. Mejor argumento en contra

«Una cuenta de prueba con rol de administrador en producción es una puerta trasera». Respuesta: el emisor reservado no es presentable por OIDC, la sesión dura ≤ 2 h, el *token* solo vive en un parámetro cifrado con acceso de mínimo privilegio, y cada emisión queda auditada. El riesgo residual es el del propio acceso a Systems Manager, que ya permite administrar la instancia.

## 6. Condición de cambio

Reabrir si el núcleo deja EC2 (otro servicio de cómputo), si una auditoría encuentra una sesión de prueba usada fuera de la CI o si el proveedor OIDC ofrece usuarios de prueba federados sin costo.

## 7. Verificación

- Prueba de la migración: insertar `is_test_account = true` con otro emisor falla por `ck_app_user_test_account`; una sesión de prueba con vigencia de 3 h falla por `ck_user_session_test_ttl` (prueba de módulo `identity`).
- Prueba del comando: no escribe *tokens* en la salida estándar; registra una fila de auditoría por emisión.
- E2E por rol contra el entorno con TOTP real; evidencia prevista EV-### de la compuerta F2.
- [NO VERIFICADO] permisos exactos del rol de la CI hasta el lote de infraestructura de F2.
