---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: dev-infra, seguridad
informed: tesista
---

# ADR-0017 · Volcado lógico programado y ensayo de restauración registrado

Fija cómo se cumplen el respaldo diario y semanal y el ensayo de restauración. Toca DLT-008 (respaldo), DLT-041 (ventana de recuperación a un instante de 1 día), RNF-08 (RTO ≤ 1800 s, RPO ≤ 300 s), CP-30, D-16 (planificador), DLT-017 (tareas de plataforma solo globales), FE-97 y DAT-01 (copia fuera de la cuenta). No cambia el QUÉ: no lleva delta.

## 1. Contexto

La base gestionada ofrece recuperación a un instante con retención de 1 día en el plan elegido (DLT-041), insuficiente para recuperar un error detectado días después. DLT-008 pide además copias lógicas diaria y semanal y un ensayo de restauración con cifras. El ayudante de `pg_cron` se retiró en `audit/V1_15`: las tareas periódicas las corre el planificador propio.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Tarea `dump` del planificador (módulo `operations`) que ejecuta `pg_dump -Fc` con un rol de solo lectura y escribe por flujo en un depósito propio, versionado y cifrado | Sin servicio nuevo; una ejecución por ventana y reintentos de D-16; restaurable en cualquier PostgreSQL | El núcleo necesita el cliente de PostgreSQL en su imagen |
| B | Solo instantáneas de la base gestionada | Cero código | No portable; no cubre la copia fuera de la cuenta; retención limitada en el plan gratuito |
| C | Función de nube programada con el cliente empaquetado | Aísla la carga | Otra superficie de despliegue, red hacia la base y arranque en frío |
| D | No cambiar: solo la ventana de 1 día | Sin costo | Incumple DLT-008 y FE-97 |

## 3. Decisión

Opción A. El volcado diario va al prefijo `daily/` (retención 7) y el semanal a `weekly/` (retención 4) por ciclo de vida del depósito, etiquetado `spazia:protected`. La copia fuera de la cuenta sigue DAT-01 y se muestra como `missing` hasta que exista [NO VERIFICADO]. El ensayo se registra en `backup_drill`; la base rechaza un ensayo `passed` sin cifras o fuera de meta (`ck_backup_drill_passed`). `operations` declara la dependencia a `scheduling` y registra los tipos `dump`, `purge`, `partition_maintenance` y `maintenance_plan`.

## 4. Consecuencias

- **Buenas.** Cifras de RTO y RPO trazables a una fila EV; respaldo portable a otro motor PostgreSQL.
- **Malas.** El volcado carga la base durante su ejecución (se programa de madrugada, hora de Lima); la imagen del núcleo crece con el cliente.
- **Obligaciones.** Migración `operations/V202611261350`, rutas `/api/v1/backups` y `/api/v1/backup-drills`, IaC del depósito en el lote dueño (LOTE-F3-06/07) y runbook de restauración.

## 5. Mejor argumento en contra

«El volcado lógico de una base que crece no escala.» Respuesta: con el volumen MEDIDO de la tesis (decenas de MB) el volcado tarda minutos; la condición de cambio fija el umbral para pasar a instantáneas más copia entre cuentas.

## 6. Condición de cambio

Reabrir si el volcado MEDIDO supera 15 min o 5 GB, si el RTO MEDIDO de un ensayo supera 1800 s o si el plan de la base ofrece retención mayor sin costo. La reabre el arquitecto.

## 7. Verificación

CP-30: ensayo a una instancia nueva con RTO y RPO MEDIDOS, registrado con `POST /api/v1/backup-drills` y su `evidence_ref`; la prueba de migración comprueba que `passed` con `rto_seconds = 1801` se rechaza. Fila EV del ensayo en la compuerta F3.
