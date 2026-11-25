# Arquitectura como código

Descripción de la arquitectura de la plataforma en texto versionable: diagramas C4 en Mermaid derivados del diseño y registro de versiones. Se actualiza en el mismo *commit* que el cambio que la afecta (06 §4.3).

## Índice

| Documento | Contenido | Fuentes de diseño | Estado |
|---|---|---|---|
| [c4-context.md](c4-context.md) | Nivel 1: personas por rol, nodo de borde, IoT Core y proveedores externos | 03 §6; D-01, D-09, D-10, D-17, D-23, D-28; SD-10 | Inicial |
| [c4-containers.md](c4-containers.md) | Nivel 2: web, núcleo, nodo, emulador, cola, base, depósitos y observabilidad | 03 §6; D-02 a D-08, D-13, D-22, D-27; SD-05, SD-13 | Inicial |
| [c4-components.md](c4-components.md) | Nivel 3: los 16 módulos del núcleo y sus dependencias | 03 §6; 06 §3; D-02, D-10, D-16, D-17, D-23, D-24 | Inicial |
| [data-model.md](data-model.md) | Modelo de datos: 47 tablas con columnas, claves, índices por patrón AP-01 a AP-30, particiones, retención, datos personales y dueño por módulo | 03 §4; D-04, D-11, D-18; SD-07; RS-04; SPEC-001 | Borrador |
| [versions.md](versions.md) | Versión fijada de cada componente con su fuente y fecha de verificación | 06 §3 | Vacío hasta F0 |

## Convenciones

- **Sintaxis.** Mermaid `flowchart`, que renderiza en GitHub y permite las clases de color de la convención del diseño.
- **Colores.** Amarillo, personas; azul, navegador; verde, plataforma de código propio; naranja, servicios de nube administrados; violeta, borde (nodo); gris, proveedores y sistemas externos. Borde discontinuo: módulo cuyo contenido o dependencias están pendientes de F0.
- **Procedencia.** Cada diagrama cita los identificadores de diseño que lo sostienen (D-##, SD-##, INV-##, DLT-###). Nada se dibuja que el diseño no diga; lo que falta se marca «pendiente de F0».
- **Deltas.** Si un delta activo modifica lo que se dibuja, el diagrama refleja el estado vigente y cita el delta.

## Por crear

06 §4.3 prevé estas vistas además de los diagramas C4; quedan pendientes de F0 o de la especificación que las introduce:

- Secuencias por flujo, a partir de los flujos F-## del documento 03.
- Vista de red y de seguridad con sus fronteras de confianza (D-13, 03 §8).

**Estado.** Diagramas de contexto, contenedores y componentes creados a partir del diseño; versiones pendientes de F0.
