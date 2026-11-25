# Módulo `notification`

**Estado.** Esqueleto: solo existen el paquete y su declaración de fronteras. Sin lógica ni tablas todavía (SPEC-005; el contenido llega en F1).

## 1. Responsabilidad
Destinatarios, canales, bandeja, avisos públicos, boletín, encuestas y presupuesto diario; el correo entra por un puerto con un adaptador por proveedor. Fuente: 06 §3, D-17. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía por ahora (el paquete raíz `pe.edu.pucp.tesis.spazia.notification` solo contiene `package-info.java`; la implementación irá en `notification/internal/`). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`, `identity`, `alerting`, `booking`, `reporting`, `operations`, `scheduling`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Sin tablas todavía. El modelo de datos está en `docs/specs/SPEC-001-modelo-datos.md`; las migraciones entran con el módulo en F1.

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que la caída del proveedor de correo degrade la función y no la plataforma (INV-09) y el tope del presupuesto diario.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-17. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
