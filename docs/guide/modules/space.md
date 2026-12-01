# Módulo `space`

**Estado.** Catálogo, polígono, capas del mapa y fotos en dos pasos (LOTE-F2-04); esquema y variables (F1); consulta publicada para la API pública (LOTE-F4-05) y zonas de conteo versionadas (LOTE-F4-07); plantillas por tipo de espacio (LOTE-F5-07, SPEC-030).

## 1. Responsabilidad
Espacios, zonas, variables habilitadas, geografía y fotos. Fuente: 06 §3, D-22. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Pública: `SlugGenerator` (paquete raíz `pe.edu.pucp.tesis.spazia.space`), que genera el `slug` opaco de un espacio: 10 caracteres base32 en minúscula (`^[a-z2-7]{10}$`) con `SecureRandom`, sin relación con el nombre del lugar. Sirve de ruta pública y QR sin exponer el nombre (cierra la deuda técnica n.º 2). `SpaceDirectory` (variables habilitadas con su rango válido, zona horaria y pertenencia de una zona) y `EnabledVariable`, que usa la ingesta. REST FE-82: `GET /api/v1/spaces/{space_id}/variables` (usuario, operador, administrador) y `PUT /api/v1/spaces/{space_id}/variables/{variable_code}` (solo administrador, DLT-037), en `SpaceVariableController`, con errores RFC 9457 y umbrales validados contra el rango del catálogo. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared` y `shared :: web`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
Migración `backend/src/main/resources/db/migration/space/V1_02__space_init.sql`: `space`, `zone`, `variable_catalog`, `space_variable` y `space_photo` (columnas en `docs/architecture/data-model.md`; modelo en `docs/specs/SPEC-001-modelo-datos.md`). La semilla repetible `R__space_variable_catalog.sql` carga con *upsert* por `code` las 4 variables del catálogo (entre ellas `temperature`); las plantillas por tipo de espacio esperan `space_template` (F5).

## 4. Eventos
Publica `SpaceArchived` (F2) y `ZoneSetPublished` (F4, ver abajo). Las relaciones previstas están en `docs/architecture/c4-components.md`.

`SpaceDirectory` (LOTE-F1-05) suma `profile(spaceId)` (`SpaceProfile`: capacidad, umbrales de ocupación, zona horaria y `OpeningHours`) y `variableUnit`, para que otros módulos no lean la tabla `space`.

## 4.1. Almacén de fotos (D-22, ADR-0013)
`PhotoStorage` tiene dos adaptadores que elige `spazia.photos.storage`: `local` (por defecto; disco, para desarrollo y pruebas) y `s3` (nube; `S3PhotoConfig`). En `s3` las subidas prefirmadas solo van a `incoming/` y las variantes sin EXIF solo a `media/`, el único prefijo que lee la CDN; `CloudFrontPhotoSigner` firma con política fija y solo claves `media/` (el original lleva el EXIF del autor). La clave privada (PEM PKCS#8) se lee una vez de Parameter Store (SecureString) y solo vive en memoria; si falta configuración o la clave es inválida, el núcleo no arranca. Variables: `SPAZIA_PHOTOS_STORAGE`, `SPAZIA_PHOTOS_BUCKET`, `SPAZIA_PHOTOS_REGION`, `SPAZIA_PHOTOS_BASE_URL` (por defecto el origen permitido), `SPAZIA_PHOTOS_KEY_PAIR_ID` y `SPAZIA_PHOTOS_PRIVATE_KEY_PARAMETER` (por defecto `$SPAZIA_PARAMETER_PATH/photos/signing-private-key`). Pruebas: `S3PhotoStorageTest` y `CloudFrontPhotoSignerTest`, con dobles en memoria y sin AWS real.

## 5. Invariantes que protege
Es la raíz de datos: todo lo operativo cuelga de un `space_id`. Protege (con pruebas de esquema de `shared/schema/`) que ninguna tabla operativa exista sin `space_id` y que el alcance por espacio se respete.

## 6. Pruebas
`SpaceVariablesTest` (R17: habilitar y deshabilitar cambia lo que acepta la ingesta; el operador recibe 403), `ModuleBoundariesTest` (CP-03, fronteras) y `SlugGeneratorTest` (1000 *slugs* con el formato esperado y sin colisión), más las pruebas de esquema de `shared/schema/` sobre estas tablas. `./mvnw -B -ntp verify` → 51 pruebas, 0 fallas (MEDIDO en el lote; sin fila EV).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); D-22; `slug` opaco de 10 caracteres base32 [SUPUESTO] sin delta (LOTE-F1-01). Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## Preguntas de defensa
1. **¿Por qué el `slug` es aleatorio y no derivado del nombre?** Aparece en la URL pública y el QR; derivarlo del nombre expondría el lugar. Ver `SlugGenerator`.
2. **¿Qué pasa si dos `slug` chocan?** Hay 32^10 combinaciones y una restricción de unicidad en `space` rechaza el duplicado; el reintento lo definirá la lógica de dominio [SUPUESTO].
3. **¿Por qué el catálogo se siembra con un archivo repetible?** Una migración `R__` se reaplica cuando cambia y usa *upsert*, de modo que el catálogo es idempotente.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/space/`.

## F2 · Catálogo, mapa y fotos
`SpaceController`, `ZoneController`, `BoundaryController` y `MapLayerController` administran espacios, zonas, polígono (`Polygons`, `SpaceGeometry`) y capas del mapa. `SpaceArchived` avisa a identidad y reservas. La migración `V202611261010__space_map_layers_and_uploads.sql` agrega capas, el estado `pending` de las fotos y su vencimiento.
**Fotos (ADR-0013).** `POST …/photo-uploads` devuelve una URL PUT prefirmada de vida corta hacia el prefijo `incoming/`; tras la confirmación, `PhotoProcessor` e `ImageProcessor` validan, eliminan EXIF y generan miniatura y tamaño medio. Se sirven por la CDN con URL firmadas (`CloudFrontPhotoSigner`, política fija y grupo de claves; `Photo.url_expires_at`); la clave privada vive en un parámetro cifrado y en la IaC solo va la pública. Ninguna imagen de cámara entra en este flujo (INV-07).
**Origen de la CDN.** El respaldo de la SPA es una función de la CDN (`spa-fallback`) que reescribe a `/index.html` las rutas sin extensión solo en el comportamiento del depósito web; sustituye al antiguo `custom_error_response` global, que convertía los 401, 403 y 404 de la API en `index.html` con 200 (ADR-0010).

## Preguntas de defensa
1. **¿Por qué subir directo al almacén?** Evita cargar la memoria de la instancia con imágenes y deja el procesamiento reconstruible desde la base (ADR-0013).
2. **¿Para qué firmar las URL de la CDN?** El depósito es privado; la firma limita quién y hasta cuándo ve una foto.
3. **¿Por qué el respaldo SPA solo en el origen web?** Para que los errores de `/api/*` y `/auth/*` lleguen como errores y no como una página HTML con 200.

## F4 · API pública (LOTE-F4-05, SPEC-022)
`PublicSpaceQuery` entrega a `integration` la ficha publicable de los espacios activos (nombre, tipo, zona horaria, ubicación y aforo), acotada al alcance de la clave; `integration` no lee la tabla `space`.

## F4 · Zonas de conteo versionadas (LOTE-F4-07, SPEC-024, DLT-017)
```mermaid
flowchart LR
  A[admin: POST zones] --> R[Validación de polígonos y ancho]
  R --> V[Nueva versión del conjunto; la anterior queda inactiva]
  V --> E[ZoneSetPublished] --> D[devices: Shadow zones]
```

- `GET /spaces/{space_id}/zones` y `/zones/versions` para operador y administrador; publicar es solo de `admin`. Cada publicación crea un conjunto nuevo: las filas anteriores no se reescriben, solo dejan de estar activas, de modo que un conteo antiguo conserva su referencia.
- Límites: hasta 20 zonas y 32 vértices, imagen de calibración de 160 a 320 px. Con `node_id`, ese nodo debe pertenecer al espacio (404) y tener el conteo activo (409), lo que responde `devices` por el puerto `ZoneTargets`.
- Cada zona listada (vigentes y versiones) lleva `created_by_name`, el nombre visible de quien la publicó, que `ZoneController` obtiene en una sola consulta por el puerto `UserNames` de `shared` (lo implementa `identity`); si la persona ya no existe, el campo se omite.
- `ZoneCatalog` es la lectura publicada de zonas por versión. La migración `V202611281300__space_f4` agrega `created_by`, `image_width_px` y `zone_set_version`. La forma de los polígonos se valida en la aplicación; la restricción en la base no se creó.

## F4 · Nombre del espacio para textos (LOTE-F4-08)
`SpaceDirectory` suma `name(spaceId)`, el nombre visible del espacio, implementado en `JdbcSpaceDirectory` con una consulta a `space`. Lo usa la herramienta T-20 del asistente (borrador de aviso) para redactar sin leer la tabla de este módulo; ver [`assistant.md`](assistant.md).

## Preguntas de defensa · F4
1. **¿Por qué las zonas son versionadas?** Un conteo se interpreta con el polígono vigente cuando se tomó; reescribirlo cambiaría el sentido de datos ya guardados. Ver [`JdbcZoneCatalog`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/JdbcZoneCatalog.java) y [`ZoneVersionIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/space/internal/ZoneVersionIT.java).
2. **¿Cómo se evitan dos publicaciones con el mismo número?** `publish` toma un bloqueo consultivo por espacio antes de calcular la versión siguiente. Ver [`JdbcZoneCatalog`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/JdbcZoneCatalog.java).
3. **¿Cómo comprueba `space` el nodo sin depender de `devices`?** Declara el puerto `ZoneTargets` y `devices` lo implementa; la dependencia sigue yendo de `devices` a `space`. Ver [`ZoneTargets`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/ZoneTargets.java).
4. **¿Qué datos del espacio salen por la API pública?** Solo la ficha de [`PublicSpaceQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/PublicSpaceQuery.java), sin personas ni dispositivos.
5. **¿Cómo obtiene el asistente el nombre de un espacio?** Por el método `name` de la interfaz publicada [`SpaceDirectory`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/SpaceDirectory.java); `space` sigue siendo el único dueño de su tabla.

## F5 · Plantillas por tipo de espacio (LOTE-F5-07, SPEC-030 R5 a R7, FE-81, RF-27, NE-11)
**Qué hace y por qué.** Replica la plataforma en otro espacio sin rehacer la configuración (NE-11): el `admin` crea plantillas y, al crear un espacio con `template_id`, el espacio recibe una copia del perfil.

| Pieza | Qué hace |
|---|---|
| [`TemplateController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/templates/TemplateController.java) | `GET|POST /api/v1/space-templates`, `GET|PATCH …/{template_id}`; solo `admin`; 409 nombre repetido; archivar en lugar de borrar |
| [`TemplateProfileRules`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/templates/TemplateProfileRules.java) | Valida `SpaceTemplateProfile` (variables del catálogo, reglas, política); inválido → 422 |
| [`TemplateStore`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/templates/TemplateStore.java) | Tabla `space_template`; cada edición sube `version` en el mismo `UPDATE` |
| [`TemplateWriteLimit`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/templates/TemplateWriteLimit.java) | 30 escrituras por minuto y persona (DLT-028, ámbito `template_write` de `rate_bucket`) |
| `JdbcSpaceTemplates` | Implementa el puerto `space.api.SpaceTemplates` (lectura) |

**Cómo fluye.** `SpaceController` crea el espacio, habilita las variables del perfil, guarda `template_id` y `template_version` y publica `space.SpaceCreatedFromTemplate` con la copia del perfil, en la misma transacción. `booking` (`TemplatePolicyCopier`) copia la política y `alerting` (`TemplateRuleCopier`) las reglas con `@EventListener` síncrono: si una copia falla, el alta entera se revierte (R6).

**Reglas que protege.** Editar el espacio no cambia la plantilla y editar la plantilla no cambia espacios ya creados, porque cada espacio guardó su copia y la versión usada. Cinco plantillas iniciales (R5); la migración `V202611292331__space_template_event_name.sql` corrige el nombre «Espacio de eventos» (A15). Alta y edición se auditan (`space.template_*`).

Decisión: en la creación manda el cuerpo de la solicitud y el perfil de la plantilla aporta reglas, política y variables (DPR-100, A14); alternativa descartada: que el perfil pise el cuerpo, que sorprendería a quien llenó el formulario.
Decisión: la copia viaja en un evento síncrono y no en `@ApplicationModuleListener`, para que espacio, política y reglas nazcan o fallen juntos; `space` no depende de `booking` ni de `alerting`.

**Pruebas.** [`SpaceTemplateFlowTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/space/internal/templates/SpaceTemplateFlowTest.java): perfil con variable inexistente → 422; operador → 403; el espacio copia variables, regla y política; editar la plantilla sube la versión y no cambia el espacio; editar el aforo del espacio no cambia la plantilla.

**Pregunta de defensa.** **¿Por qué copiar y no referenciar la plantilla?** Una referencia viva haría que un cambio de la plantilla alterara espacios en operación sin que su operador lo decida; la copia más la versión dejan trazado el origen sin acoplarlos (R6).

**Consulta publicada para SensorThings (LOTE-F5-07).** `PublicSpaceQuery` suma `publicDataSpaces` (espacios activos con datos públicos del ámbito de la clave) y `variableCatalog`, que usa la fachada de `integration` sin leer tablas de `space`.

## F5 · Cimientos (LOTE-F5-01)
La migración [`V202611291040`](../../../backend/src/main/resources/db/migration/space/V202611291040__space_f5.sql) crea `space_template`, siembra cinco plantillas del sistema (valores [SUPUESTO] editables) y guarda en `space` la versión copiada. El lote publica [`SpaceTemplates`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/api/SpaceTemplates.java).

## CAMBIO-019 · Pronóstico del tiempo opcional por espacio (mejora 12)
**Justificación.** Ayuda a decidir cuándo ir y cuándo reprogramar. Como un espacio puede ser abierto, techado, semicerrado o cerrado, el pronóstico es opcional y depende de su cubierta.
**Reglas.** Sin configuración, desactivado. Al guardar sin indicar `enabled`, se activa si la cubierta es `open` o `semi_open` y se desactiva en otro caso. El administrador elige variables (lluvia, temperatura, viento), umbral de lluvia (10 a 100 %, 60 por omisión) y unidades. Posición: centro del contorno; si no hay, latitud y longitud escritas.
**Fuente y marcos.** Open-Meteo ([ADR-0030](../../adr/ADR-0030-pronostico-opcional-con-open-meteo.md); https://open-meteo.com/en/docs; condiciones: https://open-meteo.com/en/terms), con códigos de tiempo de la OMM; atribución «Datos: Open-Meteo.com (CC BY 4.0)» (texto oficial [NO VERIFICADO]). La presentación en la ficha se orienta, sin declarar conformidad, por ANSI/ISA-101.01 (color solo en el aviso), ISO 9241-112 (rótulos y unidades), ISO/IEC 30141 (fuente externa separada de la medición propia), ISO 37120 e ISO 37122:2019 (información para la ciudadanía) y S. Few, *Information Dashboard Design* (vista compacta) [NO VERIFICADO: textos no consultados].
**Técnicas y tecnologías.** Puerto `ForecastSource` y adaptador [`OpenMeteoForecastSource`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/weather/OpenMeteoForecastSource.java) (coordenadas a 2 decimales, 24 h, espera de 4 s); [`WeatherService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/space/internal/weather/WeatherService.java) con caché en memoria de 45 min (5 min tras una falla). Si la fuente falla, responde `available = false` y la vista no muestra el pronóstico.
**API, tablas y eventos.** `GET` y `PUT /api/v1/spaces/{space_id}/weather-settings` (lectura: operador y administrador; escritura: administrador, auditada como `space.weather_settings`) y `GET /api/v1/spaces/{space_id}/weather`. Tabla `space_weather_setting` (`V202611302101__space_weather_settings.sql`). API pública Java: `SpaceWeatherQuery`. Invariantes: alcance por espacio y degradación sin error.
**Indicadores.** Ningún IND del catálogo cambia; el pronóstico es una estimación externa (ESTIMADO) y no se mezcla con lo medido.

```mermaid
flowchart LR
  A{Activado y con posición} -- no --> N[Sin pronóstico]
  A -- sí --> C{Caché vigente}
  C -- no --> O[Open-Meteo]
  C -- sí --> V[Ficha, mapa y consejos]
  O -- responde --> V
  O -- falla --> N
```

**Configuración.** Espacios > botón de pronóstico de la fila > cubierta, variables, umbral y unidades > guardar. Opcionales del núcleo: `spazia.weather.url` y `spazia.weather.timeout`. No requiere claves.

**Preguntas de defensa.**
1. **¿Por qué no está siempre activo?** En un espacio cerrado la lluvia no condiciona el uso.
2. **¿Se envían datos personales a la fuente?** La consulta lleva la posición del espacio redondeada, unidades y variables; no lleva datos de personas.
3. **¿Qué ocurre si la fuente cae?** La vista omite el pronóstico y se reintenta tras 5 min ([`WeatherServiceTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/space/internal/weather/WeatherServiceTest.java)).
4. **¿La caché se comparte entre réplicas?** No: es memoria de cada instancia.
