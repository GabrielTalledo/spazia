# Especificaciones

Cada funcionalidad se especifica antes de implementarse, en un archivo `SPEC-###-<tema>.md` con numeración correlativa (06 §4.1). La plantilla es `template.md`: un encabezado de identificadores y seis apartados.

| Apartado | Contenido |
|---|---|
| Encabezado | FE, RF, RNF, D, INV, PV/CP, SD y deltas activos que la especificación cubre, y las fuentes leídas íntegras |
| 1. Requisitos | Historias por rol, requisitos «cuando <condición>, el sistema debe <respuesta>» numerados R1, R2…, criterios dado/cuando/entonces y fuera de alcance |
| 2. Diseño | Contratos, módulos, datos y migraciones, eventos, seguridad por rol y espacio, observabilidad |
| 3. Tareas | De medio día como máximo, cada una con «cubre: R#» y su prueba clave |
| 4. Verificación | Comandos, resultado esperado, filas de evidencia y capturas previstas |
| 5. Antecedente en el prototipo | Qué se consultó, qué idea se toma y qué se mejora |
| 6. Riesgos | Riesgos, marcas [SUPUESTO] y preguntas abiertas |

## Reglas

- Se escribe a partir de las secciones de los documentos de diseño leídas íntegras y de los deltas activos, no de resúmenes.
- Los contratos de `contracts/` se fijan antes que las implementaciones que los usan; una especificación que cambia un contrato lo declara en el apartado 2.
- Los criterios son verificables; una prueba nunca se ajusta para que pase.
- Una especificación cerrada actualiza, en el mismo *commit*, las ADR afectadas, `docs/architecture/` y la página del módulo en `docs/guide/`.
- Las especificaciones no nombran herramientas de desarrollo ni el lugar de validación.

## Índice

| SPEC | Tema | Estado |
|---|---|---|
| SPEC-001 | Modelo de datos fundacional: 47 tablas, claves, índices, particiones y retención | borrador |
| SPEC-002 | Contratos v1: sobre y mensajes del nodo, configuración y órdenes, AsyncAPI, OpenAPI del núcleo y pública, SSE, herramientas del asistente y compatibilidad | borrador |
| SPEC-003 | Mapa de módulos y puertos, identidad y autorización, perímetro y límites de tasa, reversión y restauración, estructura de la IaC | borrador |
| SPEC-004 | Sistema de diseño, preferencias de apariencia y mapa de navegación | borrador |
| SPEC-005 | Esqueletos del núcleo, la web, el nodo y el emulador | borrador |
| SPEC-006 | Cadena de datos del nodo al navegador: contratos, esquema, ingesta, tiempo real, órdenes, agente y emulador (F1) | borrador |
| SPEC-007 | Nube de `prod`: IaC de `persistent` y `environment`, encendido por ventanas y despliegue por la CI (F1) | borrador |
