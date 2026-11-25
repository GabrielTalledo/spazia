# SPEC-### · <tema en una frase>

| Campo | Valor |
|---|---|
| **Fase** | F# |
| **Estado** | borrador · en revisión · aprobada · implementada · verificada |
| **FE** | FE-## … |
| **RF** | RF-## … |
| **RNF** | RNF-## … |
| **D** | D-## … |
| **INV** | INV-## … |
| **PV/CP** | PV-## · CP-## … |
| **SD** | SD-## … |
| **Deltas activos** | DLT-### … (o «ninguno») |
| **Fuentes leídas íntegras** | documento y sección, por ejemplo «02 §5.3», «03 D-07» |

Marcas permitidas: [SUPUESTO] para lo que se decide sin respaldo del diseño, «Pregunta abierta:» para lo que decide el responsable del producto y [NECESITA ACLARACIÓN] para lo que impide aprobar la especificación. Las cifras llevan MEDIDO, CALCULADO o ESTIMADO.

## 1. Requisitos

**Historias por rol.** Como `user`, `operator` o `admin`, quiero … para ….

**Requisitos.** Formato «cuando <condición>, el sistema debe <respuesta>», numerados.

- **R1.** Cuando …, el sistema debe ….
- **R2.** Cuando …, el sistema debe ….

**Criterios de aceptación.** Uno o más por requisito, verificables, en la forma dado/cuando/entonces.

- **R1.** Dado …, cuando …, entonces ….

**Fuera de alcance.** Lo que esta especificación no cubre y dónde se cubre.

## 2. Diseño

- **Contratos.** Rutas, mensajes, esquemas y eventos que se crean o cambian en `contracts/`, con su versión.
- **Módulos.** Módulos del núcleo afectados y su API pública; dependencias permitidas.
- **Datos y migraciones.** Tablas, claves, índices, particiones y migración por módulo.
- **Eventos.** Eventos internos que se publican o consumen.
- **Seguridad por rol y espacio.** Quién puede qué y sobre qué espacio; autorización en el servidor.
- **Observabilidad.** Registros, métricas y alarmas que la funcionalidad aporta.

## 3. Tareas

Cada tarea dura como máximo medio día y nombra su prueba clave.

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | … | R1 | … |
| T2 | … | R2 | … |

## 4. Verificación

- **Comandos.** Los que ejecutan las pruebas y las verificaciones de la funcionalidad.
- **Resultado esperado.** Por comando.
- **Filas de evidencia previstas.** EV-### por cada medición.
- **Capturas previstas.** FIG-### por vista terminada: vista, rol, ancho y tema.

## 5. Antecedente en el prototipo

Qué se consultó del prototipo anterior, qué idea se toma y qué se mejora. Si no hay antecedente, «ninguno». Fuera de `frontend/` no se copia código ni migraciones: se toman ideas, lecciones y defectos. Del `frontend/` del MVP pueden importarse archivos (DLT-029): lista aquí cada uno con su ruta de origen, qué se adapta y qué se mejora, y su fila en `.dev/policy/frontend_importados.csv`.

## 6. Riesgos

Lo que puede fallar, su probabilidad e impacto, la mitigación y la marca [SUPUESTO] de lo no respaldado. Las preguntas abiertas se listan aquí con «Pregunta abierta:».
