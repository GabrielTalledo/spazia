# Módulo `occupancy`

**Estado.** Esqueleto: solo existen el paquete y su declaración de fronteras. Sin lógica ni tablas todavía (SPEC-005; el contenido llega en F1).

## 1. Responsabilidad
Conteos, agregados y nivel de ocupación con histéresis. Fuente: 03 §6. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía por ahora (el paquete raíz `pe.edu.pucp.tesis.spazia.occupancy` solo contiene `package-info.java`; la implementación irá en `occupancy/internal/`). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Sin tablas todavía. El modelo de datos está en `docs/specs/SPEC-001-modelo-datos.md`; las migraciones entran con el módulo en F1.

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá que el nivel no oscile ante ruido (histéresis) y que `n=0` o un valor nulo no se lea como cero medido.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 03 §6. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
