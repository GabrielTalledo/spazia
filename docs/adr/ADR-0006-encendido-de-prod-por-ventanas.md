---
status: "proposed"
date: 2026-11-25
decision-makers: tesista
consulted: arquitecto, dev-infra
informed: orquestador, qa
---

# ADR-0006 · Encendido de `prod` por ventanas de prueba

Registra cómo `prod` evita el costo continuo en F1. Toca D-03, D-14, SD-13, INV-13, INV-15, INV-16, RNF-11, DLT-003, DLT-032 y la pregunta DAT-09. Cambia el QUÉ de SD-13 («continuo desde el día 2»), así que va con un delta propuesto.

## 1. Contexto

Con la CDN `pay_as_you_go` (DLT-003), `prod` continuo cuesta 45,38 USD/mes [CALCULADO, 06 §10], frente a un presupuesto de 25 USD con el primer aviso en 21,25 USD (DLT-032). Una base RDS detenida vuelve a arrancar sola a los 7 días, así que detenerla no basta. Si no se decide, el primer mes supera el presupuesto.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | No cambiar: `prod` continuo desde el día 2 (SD-13) | Cumple SD-13 literal; la sonda observa siempre | 45,38 USD/mes > 25 USD; rompe RNF-11 e INV-15 |
| B | Ventanas: `power_on=false` y `apply` retira lo efímero (base con instantánea final, cómputo, IP, CDN); `persistent` se queda | ≈ 0,043 USD/h [CALCULADO, 03 §9]; ≈ 420 h/mes bajo el 85 %; prueba VI-11 y CP-32 en cada ciclo | Arranque de varios minutos; requiere disciplina; sin servicio fuera de ventana |
| C | Perfil P1 continuo (base en contenedor, 20,27 USD/mes [CALCULADO, 03 §9]) | Siempre disponible | La instancia guarda estado: rompe INV-13 y VI-01 en `prod` |
| D | Detener la base y el cómputo sin retirarlos | Arranque rápido | RDS se reinicia a los 7 días; la IP y la CDN siguen cobrando |

## 3. Decisión

Opción B. Criterios: costo dentro de RNF-11 (peso 3), INV-13 intacto (peso 3), coherencia con D-14 que ya enciende por fases (peso 2). La red queda creada (sin costo); cada ventana se anota con su costo leído.

## 4. Consecuencias

- **Buenas.** Costo acotado; cada cierre y apertura ensaya la restauración (VI-11).
- **Malas.** `prod` no da servicio fuera de ventana; INV-16 solo se observa encendido.
- **Obligaciones.** SPEC-007 R25 a R28; procedimiento en `infra/tofu/environment/README.md` y `docs/guide/`; delta propuesto sobre SD-13.

## 5. Mejor argumento en contra

«El piloto exige servicio continuo; las ventanas no prueban la operación real.» Respuesta: el piloto (38,06 USD [CALCULADO, 03 §9]) es una decisión de DAT-09 aparte; esta ADR rige F1 y se reabre ahí.

## 6. Condición de cambio

DAT-09 resuelto a favor del modo continuo, un presupuesto mayor o un costo MEDIDO por hora que supere 0,06 USD. La reabre el tesista.

## 7. Verificación

`tofu plan` con `power_on=false` (solo retiros esperados, nada protegido); CP-32 por ciclo; EV de costo por ventana.
