# Módulo `assistant`

**Estado.** Esqueleto: solo existen el paquete y su declaración de fronteras. Sin lógica ni tablas todavía (SPEC-005; el contenido llega en F1).

## 1. Responsabilidad
Conversaciones, herramientas y cuotas del asistente; sus herramientas son los servicios de aplicación y el modelo entra por un puerto. Fuente: 06 §3, D-10. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía por ahora (el paquete raíz `pe.edu.pucp.tesis.spazia.assistant` solo contiene `package-info.java`; la implementación irá en `assistant/internal/`). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`, `telemetry`, `occupancy`, `booking`, `alerting`, `reporting`, `devices`, `recommendation`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Sin tablas todavía. El modelo de datos está en `docs/specs/SPEC-001-modelo-datos.md`; las migraciones entran con el módulo en F1.

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que el asistente no tenga acceso propio a datos (misma autorización que la interfaz) y que la caída del modelo degrade solo esta función (INV-10).

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-10. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
