---
status: "accepted"
date: 2026-11-23
decision-makers: autor del proyecto
consulted: documentos de diseño 02 a 06, suplementos SD-01 a SD-18 y deltas DLT-001 a DLT-020
informed: quien desarrolle, revise o audite el producto
---

# ADR-0001 · Estado vigente de las decisiones de arquitectura

Esta ADR registra, en una sola tabla, qué se decidió en D-01 a D-31, qué completan los suplementos SD-01 a SD-18, en qué estado está cada decisión tras los deltas activos y cuál es la objeción más fuerte a cada una. Los identificadores (D-##, SD-##, INV-##, RF-##, PV-##, CP-##, DLT-###) son referencias de diseño: el texto íntegro se lee en su sección de origen. Cada decisión o suplemento posterior es una ADR nueva (`ADR-####-<tema>.md`, plantilla en `template.md`).

## 1. Contexto

La plataforma es un sistema de borde y nube para espacios recreativos al aire libre: un nodo mide ambiente y ocupación, la nube almacena, evalúa y avisa, y las personas consultan, reservan y operan desde una aplicación web. El diseño evaluó 31 decisiones (D-01 a D-31) con una matriz de criterios ponderados, un análisis de sensibilidad y el arrepentimiento máximo (documento 03, §1 a §5). Tres decisiones se reubicaron fuera de la arquitectura (D-25, D-29, D-30), de modo que 28 son de arquitectura.

Después de esa evaluación se añadieron los suplementos SD-01 a SD-18, que completan las secciones de los documentos 02 a 05 sin editarlos, y los deltas DLT-001 a DLT-020, que corrigen o precisan el diseño. Quien implementa necesita saber qué rige hoy sin recorrer cuatro fuentes. Un delta propuesto es provisional; uno aceptado rige; uno aplicado ya está integrado al texto. La misma tabla debe además dejar visible la objeción más fuerte a cada decisión, para reabrirla con criterio cuando cambie el contexto.

## 2. Opciones

| Opción | Descripción | Valoración |
|---|---|---|
| A | No registrar el estado y leer cada decisión en los documentos de diseño | Obliga a combinar a mano decisiones, suplementos y deltas; el estado vigente queda implícito |
| B | Copiar la tabla íntegra de 03 §3 | Pierde los suplementos y los deltas, y duplica texto que puede divergir |
| C | Una fila por decisión y por suplemento, con el estado tras deltas y la objeción en una línea, con remisión a la sección de origen | Elegida: un solo lugar, trazable por ID, sin sustituir el texto fuente |

## 3. Decisión

Se adopta la opción C. Esta ADR es el punto de partida del registro: el estado de cada decisión se actualiza al cambiar un delta y cada cambio de fondo se registra en una ADR posterior.

### 3.1 Cómo leer las tablas

- **Estado en el diseño:** Confirmada (se mantiene), Ajustada (se mantiene con cambios), Cambiada (otra alternativa gana frente al diseño independiente), Reubicada (no es decisión de arquitectura). «Frágil» indica que con otro conjunto de pesos gana otra alternativa, alcanzable por parámetro o por adaptador.
- **Estado vigente tras deltas:** el estado del diseño más el delta activo que lo modifica, con su estado entre paréntesis. Si un delta modifica la decisión, el estado vigente es el del delta; mientras esté «propuesto» es provisional y la decisión original rige salvo lo que el propio delta parametriza.
- **Mejor argumento en contra:** en las decisiones D, la objeción y su respuesta tal como figuran en 03 §3. Los suplementos SD no traen objeción en los documentos de diseño: la de cada fila se deriva del texto del suplemento y de la decisión que completa, y se marca [derivado].
- Las cifras de costo son [CALCULADO] con el modelo de 03 D-14; ninguna es [MEDIDO].

### 3.2 Decisiones D-01 a D-31

| ID | Decisión vigente | Estado vigente tras deltas | Mejor argumento en contra → respuesta |
|---|---|---|---|
| D-01 | Plataforma propia sobre AWS IoT Core, que queda detrás de un adaptador | Confirmada | «ThingsBoard ya trae consola, RPC y OTA» → no cubre reservas, operación ni asistente; habría que construir igual un *backend* y pagar ambos |
| D-02 | Monolito modular sin estado (Java 21, Spring Modulith); Python en el nodo | Confirmada (frágil: con otros pesos gana el híbrido con funciones; se eligió por menor arrepentimiento máximo) | «Con énfasis en escalabilidad gana el híbrido» → la ingesta pasa a funciones al cumplirse su condición, sin rediseño |
| D-03 | EC2 ARM en grupo de autoescalado de 1 instancia, sin balanceador; réplicas y balanceador por señal | Confirmada (frágil) | «Fargate de una tarea cuesta lo mismo y no se parcha» → sin balanceador no hay origen estable para la red de distribución ni disco para el certificado; añade una función |
| D-04 | PostgreSQL 18 en RDS, una zona, con recuperación a un punto en el tiempo | Confirmada; DLT-008 (aceptado): invariante INV-18 (el agregado coincide con su recálculo), volcado lógico diario en depósito propio, versionado y cifrado, con restauración probada, y *pool* de 10 conexiones por réplica | «Dentro de la instancia ahorra 12,95 USD/mes» → RPO de 5 min con herramienta propia y estado en la instancia; queda como contingencia por parámetro |
| D-05 | *Basic Ingest* → regla → SQS con cola de fallidos → núcleo; desconexión por eventos de presencia; cuarentena de nodo en el núcleo | Ajustada; DLT-020 (propuesto): alarmas por antigüedad del mensaje más viejo y por cola de fallidos no vacía, y campo `traceparent` en el sobre | «SQS no es necesaria por volumen» → es necesaria para no perder mensajes durante caídas y despliegues del núcleo (INV-01) |
| D-06 | Agente asíncrono en Python bajo systemd; conteo en proceso aparte; controladores reales o simulados; SQLite (WAL); capacidades declaradas en el *Shadow* | Ajustada; SD-05 la completa; DLT-012 (propuesto): flotas de 100 y 200 nodos generadas con `tools/loadgen/` | «Greengrass ya lo da» → añade un componente y costo por nodo sin cubrir el conteo; la inferencia bloquearía el bucle del agente si no va aparte |
| D-07 | Configuración por *Shadow*; acciones efímeras por tópico con vigencia; archivos por *Jobs*; reversión por versiones en el agente | Confirmada; SD-04 la completa; DLT-016 (propuesto): la vigencia de una orden es el TTL de su clase y `ttl_s` pasa a ser la duración del aviso en pantalla | «Tres mecanismos son muchos» → cada uno cubre una semántica distinta: estado, acción que caduca y despliegue de archivos |
| D-08 | SSE con NOTIFY y sondeo con `ETag` de respaldo; estáticos en S3 con CloudFront | Confirmada; DLT-003 (propuesto): el plan fijo de CloudFront depende de la elegibilidad de la cuenta y la CDN queda parametrizada (`flat` o `pay_as_you_go`) | «SSE sobre el plan fijo no está documentado» → latido de 15 s frente a 30 s de espera del origen; se verifica al inicio y el sondeo cubre el fallo |
| D-09 | Solo OIDC de Google con dominios permitidos; sesión opaca en *cookie* respaldada en PostgreSQL; roles y espacios en la base; TOTP para `admin`; enlace mágico fuera del camino base | Cambiada; SD-11 la completa (lista de dominios y de correos permitidos; sesiones de prueba) | «Un servicio administrado delega mejor la seguridad» → con un único proveedor federado, Cognito sería un intermediario que no ahorra la sesión en el servidor |
| D-10 | Modelo de lenguaje de un proveedor externo por API directa tras un puerto de modelo; modo sin IA como degradación obligatoria; Bedrock como vía alterna | Ajustada; SD-08 la completa | «Gana porque es lo único evaluado» → cierto: PV-08 evalúa un segundo modelo de igual precio con los mismos casos antes de fijar el puntaje |
| D-11 | `space_id` en toda tabla operativa y autorización en el servidor | Confirmada | «La guía de desarrollo pide seguridad a nivel de fila» → matriz de accesos probada y RLS activable |
| D-12 | us-east-1, parametrizada | Confirmada | «Los datos salen del país» → flujo transfronterizo informado en el aviso de privacidad; las latencias citadas están por medir y no deciden |
| D-13 | CloudFront como única entrada; instancia en subred pública abierta solo a la lista de prefijos de CloudFront y con cabecera secreta; base en subredes privadas; sin NAT ni API Gateway | Confirmada (frágil); DLT-003 (propuesto): CDN y WAF parametrizados (activado o no) según el plan de la cuenta | «El origen privado es más seguro» → exige subred privada sin salida (NAT de 32,85 USD/mes) y se rompe al reemplazar la instancia; se adopta al llegar el balanceador |
| D-14 | Perfil P2 (EC2 en grupo de 1 + RDS en una zona): 41,82 USD/mes en 7 espacios [CALCULADO]; encendido por fases; P1 de contingencia y P3 para operación sostenida, por parámetro | Ajustada; DLT-003 (propuesto): con la cuenta en plan gratuito, +10,13 USD/mes en S1 con pago por uso y WAF de 5 reglas [CALCULADO por la revisión]; durante el plan de 14 días rige SD-13 (producción continua desde el día 2; CFL-029) | «Con pesos de costo gana la instancia única» → sí (4,20 frente a 3,96); se protege el dato y P1 queda a un parámetro de distancia |
| D-15 | React + Vite + Tailwind + shadcn/ui con CDN y división de código | Confirmada | «El SPA no alcanzó el LCP» → se mide por factor (OC-03) |
| D-16 | Planificador propio con bloqueo por fila; EventBridge solo para la sonda | Confirmada; SD-09 fija el catálogo inicial de tareas | «Muere con la instancia» → pendientes en la base y sonda externa |
| D-17 | Puerto de notificación con Resend como proveedor de partida (≤ 100 por día); SES en producción al pasar a operación; plataforma siempre; Telegram opcional | Cambiada (frágil); DLT-015 (propuesto): valores por defecto de escalamiento, silencio y presupuesto agotado (`pending_budget`) | «Sale de AWS y añade un encargado» → SES en producción no está disponible hoy y la cuenta es temporal; el cambio es un adaptador |
| D-18 | Tabla propia particionada (`app_log`); CloudWatch para infraestructura | Confirmada; DLT-020 (propuesto): las trazas comparten la retención de 30 días de `app_log` | «Compite con los datos» → escritura por lotes; ruta a CloudWatch si crece |
| D-19 | Métricas propias, alarmas de CloudWatch y sonda externa en una función | Confirmada; DLT-008 (aceptado) la afecta sin cambiar la decisión; DLT-020 (propuesto): lista de alarmas mínimas en la IaC | «Sonda casera» → corre fuera de la instancia y su silencio también alarma |
| D-20 | OpenTofu + cloud-init + Docker *multi-stage* + CI en GitHub privado con OIDC; aprovisionamiento del nodo por guion idempotente | Ajustada; SD-12 la completa (políticas IAM e IoT como código) | «Excesivo para una instancia» → es lo que permite apagar, recrear y mudar de cuenta |
| D-21 | Monorepositorio con documentación como código | Confirmada | «Mezcla permisos» → un solo autor; CI por rutas |
| D-22 | S3 privado + CloudFront con variantes al subir | Confirmada | «Cloudinary transforma al vuelo» → dos variantes bastan |
| D-23 | API pública en el núcleo con claves, alcances y cuotas | Confirmada; SD-03 fija sus contratos (OpenAPI 3.1) | «API Gateway da planes de uso» → se activa con más de cinco clientes externos |
| D-24 | Módulo propio ligero para las tareas de operadores | Confirmada; DLT-004 (aceptado): FE-15 y RF-25 incluyen comentarios fechados, historial y prioridad, y FE-26 enlaza activos con tareas | «Ya existe Trello» → la tarea nace de una alerta y conserva su traza |
| D-25 | Identificadores en inglés; documentación en español | Reubicada (documento 06) | No aplica: no es decisión de arquitectura |
| D-26 | Modelo preentrenado primero y ajuste fino local después; la nube registra, despliega y revierte; exactitud del conteo validada en sitio | Ajustada | «El conteo no está validado» → validación propia con conteo manual simultáneo, sin imágenes (PV-14) |
| D-27 | Imagen censurada ≤ 100 KB por MQTT, devuelta en la misma petición HTTP y sin almacenamiento; la vista de configuración usa el mismo canal; ninguna imagen en S3 | Ajustada; SD-06 fija el formato; DLT-008 (aceptado): espera del núcleo ≤ 25 s (PD-56) | «S3 efímero sería más simple» → lo sería, pero RF-28 fija persistencia cero; el costo es un cliente MQTT efímero en el núcleo |
| D-28 | Nodo dividido: cómputo, cámara, pantalla y zumbador en interior tras la ventana; cabezal ambiental (UV, temperatura, humedad) en el exterior por cable; Wi-Fi del campus con punto de acceso móvil de respaldo | Cambiada; DLT-009 (aceptado): ventilador y alarma de temperatura del SoC a 70 °C, bus I²C con par trenzado de ≤ 100 pF/m y altura unificada de 7,5 a 8,5 m | «El sensor no está en el espacio» → el IUV depende del cielo y no cambia en 20 m; el riesgo es la sombra de la fachada y se mide con la prueba de representatividad |
| D-29 | Desarrollo guiado por especificaciones; acceso a la nube en solo lectura por defecto | Reubicada (documento 06) | No aplica: no es decisión de arquitectura |
| D-30 | Nombre del producto: marcador hasta la decisión final; sin registro de marca | Reubicada (fuera de la arquitectura); DLT-006 (aceptado): no se registra la marca | No aplica: no es decisión de arquitectura |
| D-31 | Anomalías y predicción con reglas y estadística robusta; sin aprendizaje automático | Confirmada | «ETS sería más preciso» → no se valida con pocas semanas de datos |

### 3.3 Suplementos SD-01 a SD-18

| ID | Decisión vigente | Estado vigente tras deltas | Mejor argumento en contra → respuesta [derivado] |
|---|---|---|---|
| SD-01 | Mapa de navegación por rol (Inicio, Panel, Mapa, Reservas, Asistente, Avisos; Operación; Administración); el menú muestra solo lo que el rol puede usar; rutas en inglés y rótulos en español | Vigente (F0 y cada fase) | «Ocultar opciones no es control de acceso» → la autorización se aplica en el servidor (D-11); el menú solo evita ofrecer lo que no se puede usar |
| SD-02 | Mapa base vectorial con respaldo ráster, zonas editables con validación de autointersección y capas de calor con rangos de categorías oficiales y umbrales de ocupación de 0,4 y 0,8, editables por `operator` | Vigente (F2); DLT-007 (aceptado): valores por defecto de la alerta combinada y capacidad del espacio | «Los rangos de color son arbitrarios» → parten de categorías oficiales (OMS para IUV, NWS para calor) y el operador los edita |
| SD-03 | Contratos en `contracts/` (JSON Schema, AsyncAPI 3, OpenAPI 3.1 con `/api/v1`, `/api/public/v1` y el chat); SSE con el primer evento inmediato y ventanas de 1 s | Vigente (F0 en v1; ampliación aditiva por fase) | «Fijar todos los contratos al inicio retrasa el código» → los contratos van antes que las implementaciones que los usan y solo crecen de forma aditiva |
| SD-04 | *Shadow* `config` de ≤ 8 KB; TTL de 60 s en órdenes interactivas y 300 s en las de mantenimiento; ≤ 3 reenvíos con el mismo `command_id` | Vigente (F1 y F3); DLT-016 (propuesto): la vigencia de la orden es el TTL de su clase y los estados de la orden son los de 03 | «Un TTL corto pierde órdenes con el nodo desconectado» → una orden vencida no debe ejecutarse (INV-08); el reenvío usa el mismo `command_id` |
| SD-05 | Agente con sellado diferido sin hora válida, límites del servicio de visión y nulo con motivo fuera del rango de luz; emulador con interfaz web de 1 a 50 nodos, escenarios, fallas, reloj de 1× a 60× y réplica de la pantalla | Vigente (F1); DLT-012 (propuesto): las flotas de 100 y 200 nodos las genera `tools/loadgen/`; DLT-018 (propuesto): PV-04 gana la fila de cola local llena a 7 días con la red cortada y arranque sin hora | «El emulador puede ocultar fallas del hardware real» → es el mismo agente con controladores simulados (D-06); el hardware se valida aparte con el nodo físico |
| SD-06 | Mensaje de conteo provisional versionado (`occupancy` v1) con intervalo y bandera de calidad; vista instantánea ≤ 128 KB binaria o JSON con imagen ≤ 90 KB; detector provisional con la misma interfaz que el definitivo | Vigente (F1 contrato; F4 interfaz de modelos) | «Un detector provisional no prueba la exactitud» → la bandera de calidad lo declara y la exactitud se valida aparte (D-26, PV-14) |
| SD-07 | Esquema completo de 35 entidades más las de sesión, TOTP, clientes de API, fotos, asistente, despliegue de modelos, cuotas, agregados y `app_log`; colas con retención de 14 días; agregados recalculados desde el minuto; una migración inicial limpia por módulo | Vigente (F0 diseño; F1 migración); DLT-008 (aceptado): invariante INV-18 sobre el recálculo de agregados | «Diseñar el esquema completo antes de migrar es especulativo» → una migración limpia por módulo y el diseño se fija en F0, no la implementación |
| SD-08 | Proveedor y modelo del asistente detrás de un puerto; identificador, versión de la API y URL base en el almacén de parámetros, nunca en el código; modo sin IA probado (CP-36) | Vigente (F4) | «Un puerto para un solo proveedor es una capa de más» → las cuotas o los términos del proveedor pueden bloquear la vía prevista; con el puerto y el modo sin IA la función degrada y la plataforma sigue |
| SD-09 | Catálogo inicial de tareas (reportes, boletín, avisos, órdenes programadas, particiones, agregados, retención, volcado, certificados, parte operativo); 3 reintentos con espera exponencial; una ejecución por ventana (`UNIQUE`) | Vigente (F3); DLT-008 (aceptado): volcado lógico en depósito propio; DLT-015 (propuesto): valores por defecto de avisos; DLT-017 (propuesto): depuración, volcado, recálculo y vencimiento de certificados solo para `admin` | «Los reintentos duplican envíos» → una ejecución por ventana garantizada por `UNIQUE` |
| SD-10 | Rótulos «Usuario», «Operador» y «Administrador»; sin cuarto rol | Vigente (F2); DLT-017 (propuesto): matriz de roles completa | «Tres roles son pocos» → la granularidad la da el alcance por espacio (D-11), no más roles |
| SD-11 | Lista de dominios y lista de correos permitidos, administradas por `admin`; sesiones de prueba por rol emitidas por un comando operativo, con vencimiento ≤ 2 h, solo para cuentas marcadas de prueba y auditadas | Vigente (F2) | «Una sesión de prueba emitida por comando es una puerta trasera» → solo cuentas marcadas de prueba, vencimiento ≤ 2 h y auditoría de cada emisión |
| SD-12 | Políticas IAM e IoT escritas como código en la IaC (mínimo privilegio, prefijo `tesis-spazia-*`, región fija); permiso de DNS acotado al registro del origen y a `_acme-challenge` | Vigente (F1) | «El mínimo privilegio frena el desarrollo» → los permisos se acotan por prefijo y región en código revisable, y ampliarlos es un cambio de la IaC |
| SD-13 | Un solo entorno en la nube (`prod`) encendido de forma continua desde el día 2 y desplegado por la CI; entorno `test` efímero solo para el ensayo de recreación (CP-32); autorreparación (INV-16) y alarmas de `IncomingBytes` y `CPUCreditBalance` | Vigente (F1); DLT-003 (propuesto): plan de la cuenta y CDN; DLT-013 (propuesto): pruebas de INV-16 e INV-18; DLT-020 (propuesto): alarmas mínimas | «Sin entorno de pruebas persistente se prueba en producción» → la CI despliega cada fusión, la recreación se ensaya en `test` y los cambios de la nube se revierten por IaC |
| SD-14 | Se reponen FE-96 (catálogo único de textos) y FE-41 (código QR con enlace profundo que exige ingreso); siguen retiradas FE-14, FE-62, FE-89 y FE-26/27 con su razón; FE-16, FE-23, FE-68 y FE-79 quedan absorbidas | Vigente (F3 y F5); DLT-004 (aceptado): FE-62, FE-89 y FE-26 se reponen y FE-27 se funde en FE-88, con 109 funcionalidades en el plan; FE-14 sigue retirada por RS-08; DLT-019 (propuesto): criterios mínimos de las repuestas | «Reponer lo retirado amplía el alcance» → el alcance no se recorta; la fase de cada una la fija DLT-004 y FE-14 sigue retirada por su riesgo |
| SD-15 | WhatsApp fuera del alcance (exige verificación de empresa y plantillas aprobadas); Telegram queda como FE-37 | Vigente (F5) | «Sin WhatsApp se pierde el canal más usado» → exige verificación de empresa y plantillas aprobadas (C-019); el puerto de notificación admite otro canal |
| SD-16 | Antes de validar: regla única de decisión (PD-04), protocolo del conteo (PD-05), RNF-17 de laboratorio (PD-32) y repeticiones en PV-01 y PV-05; PV-13 y PV-14 se ejecutan después del plan de 14 días | Vigente (F6) | «Validar al final concentra el riesgo» → el protocolo y las reglas se fijan antes de validar y las pruebas de la nube corren en cada fase |
| SD-17 | Protección de `main` con PR y verificaciones obligatorias, sin aprobación obligatoria (un solo autor); *push* solo por el guion de *push* seguro | Vigente (F0); DLT-011 (aceptado): la protección de `main` está en 06 §11 y no en 06 §13 | «Sin aprobación obligatoria no hay control de pares» → con un solo autor la barrera son las verificaciones obligatorias y el guion de *push* seguro |
| SD-18 | Calendario de 14 días más 1 de colchón desde el día de arranque; la validación en sitio y el estudio de detección van después, dentro de la temporada de IUV alto y antes del cierre de la cuenta | Vigente (todas las fases) | «Catorce días son pocos para el alcance» → el día de colchón absorbe el retraso y, si no alcanza, se informa la lista exacta de lo pendiente |

### 3.4 Deltas activos pendientes de aceptación

Los deltas «propuesto» citados arriba son DLT-003, DLT-012, DLT-013, DLT-015, DLT-016, DLT-017, DLT-018, DLT-019 y DLT-020. DLT-003 es el único que condiciona una decisión de costo y perímetro (D-08, D-13, D-14): hasta que se resuelva, la IaC parametriza la CDN y el WAF y no se crea ningún recurso persistente de la CDN. Los demás precisan valores por defecto, pruebas o generadores sin cambiar criterios. DLT-005 corrige rótulos de evidencia en el texto de 03 sin cambiar decisiones y DLT-010 corrige redacción; ninguno altera estas tablas.

## 4. Consecuencias

- **Buenas.** Hay un solo lugar para saber qué rige y por qué. Cada fila remite por ID a su sección de origen, de modo que la implementación y la auditoría parten del mismo estado. La objeción de cada decisión queda a la vista para reabrirla con evidencia, no por preferencia.
- **Malas.** La tabla resume y puede quedar atrasada si un delta cambia de estado sin actualizarla. Las objeciones de los SD son derivadas y no provienen de una evaluación con matriz.
- **Obligaciones.** Cada vez que un delta pase a «aceptado» o «aplicado», o que una ADR posterior sustituya una decisión, se actualiza la fila afectada en el mismo *commit*. Las pruebas que derivan de estas decisiones están en el documento 04 (PV-##, CP-##).
- **Pendientes de F0.** Las versiones de los componentes (`docs/architecture/versions.md`), el contenido del módulo `shared` y las dependencias del módulo `integration` no están en los documentos de diseño y se fijan en F0.

## 5. Mejor argumento en contra

«Una tabla de una línea por decisión pierde los matices que el diseño sí tiene y puede divergir de él.» La respuesta es que esta ADR no sustituye el texto de origen: cada fila lleva su ID y la lectura para especificar o implementar es siempre la sección íntegra de 03 o del suplemento, junto con los deltas activos. La tabla sirve para ubicar y para ver el estado, no para decidir.

## 6. Condición de cambio

Esta ADR se revisa cuando ocurra cualquiera de estos hechos:

1. Un delta cambia de estado (propuesto, aceptado, aplicado) y modifica una fila.
2. Una ADR posterior sustituye o precisa una decisión D-## o un suplemento SD-##.
3. Una medición de las pruebas PV o CP contradice el supuesto de una decisión; por ejemplo, una desviación sostenida entre la factura y el modelo de costos reabre D-14 (03 D-14).
4. El contexto cambia en un punto que 03 §3 declara como razón de un cambio de decisión (D-09, D-17, D-28).

## 7. Verificación

```text
grep -c "^| D-[0-9][0-9] " docs/adr/ADR-0001-estado-vigente-de-las-decisiones.md    # 31
grep -c "^| SD-[0-9][0-9] " docs/adr/ADR-0001-estado-vigente-de-las-decisiones.md   # 18
python -X utf8 tools/policy/check_terms.py
python -X utf8 tools/verify/verify.py quick
```

Cada fila con delta cita su DLT-### y se comprueba contra `docs/diseno/DELTAS.md` al revisar un lote. La coincidencia de las filas D con 03 §3 se comprueba comparando los ID y los estados al cerrar cada fase.
