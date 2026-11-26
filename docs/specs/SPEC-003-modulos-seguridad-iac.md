# SPEC-003 · Mapa de módulos, seguridad de base, identidad y estructura de la IaC

| Campo | Valor |
|---|---|
| Fase | F0 (diseño). Se implementa en F1 (IaC, perímetro, ingreso, reversión y restauración), F2 (identidad completa y matriz de roles) y F3 (tareas y despliegues de flota) |
| Estado | borrador |
| FE | FE-37, FE-38, FE-57, FE-59, FE-66, FE-73 (filas de la matriz), FE-97 (respaldo) |
| RF | RF-09, RF-21 |
| RNF | RNF-08, RNF-11, RNF-12, RNF-13, RNF-14, RNF-21, RNF-22 |
| D | D-01, D-02, D-03, D-05, D-09, D-10, D-12, D-13, D-14, D-16, D-20, D-27 |
| INV | INV-05, INV-06, INV-09, INV-10, INV-12, INV-13, INV-14, INV-15 |
| PV/CP | PV-05, PV-07 (a) a (k), PV-14, CP-03, CP-28, CP-30, CP-32, CP-36, CP-38 |
| SD | SD-08, SD-09, SD-10, SD-11, SD-12, SD-13 |
| Deltas activos | DLT-003 (CDN de pago por uso), DLT-017 (matriz de roles), DLT-019 (auditoría solo inserción), DLT-020 (alarmas mínimas), DLT-022 (tope de 30 min por corrida automatizada) |
| Fuentes leídas íntegras | 02 §1, §1.2 (RS-01, RS-10, RS-12), §3.1 a §3.3, §4.1 (RF-09, RF-21), §4.2 (RNF-08, RNF-12, RNF-13, RNF-21, RNF-22); 03 §3 (D-01 a D-03, D-09, D-10, D-12 a D-14), §5 (D-16, D-20, D-27), §6, §8, §10; 04 PV-07 y tabla de CP; 06 §3 y §10; SD-01 a SD-18; data-model §8 |

## 1. Requisitos

### Historias
- Como **administrador**, quiero que el primer ingreso con la cuenta designada me dé el rol `admin` con segundo factor obligatorio, para poner en marcha la plataforma sin credenciales en el código.
- Como **operador**, quiero ver y actuar solo sobre mis espacios y nodos, para no reconocer una alerta ajena ni ver datos de otro espacio.
- Como **usuario**, quiero ingresar con mi cuenta institucional de Google y que mi sesión se cierre si me retiran el acceso.
- Como **mantenedor**, quiero que cada módulo tenga una API pública, eventos y tablas declarados, y que la CI rechace una dependencia no permitida.
- Como **tesista**, quiero encender y apagar el entorno de la nube por fases con un parámetro, sin perder datos ni configuración, y cambiar de región sin renombrar recursos.

### Requisitos

**Módulos y puertos**
- **R1.** El núcleo debe tener exactamente los 16 módulos de [modules.md](../architecture/modules.md), cada uno con su API pública, eventos, tablas y dependencias permitidas; cuando la CI ejecuta la verificación de módulos, el sistema debe fallar ante un ciclo o una dependencia no declarada (CP-03, RNF-22).
- **R2.** Cada tabla debe tener un único módulo dueño (data-model §8) y ningún módulo debe leer ni escribir la tabla de otro sin pasar por su API pública.
- **R3.** El acceso a IoT Core (estado, órdenes, *Jobs*, certificados y cliente efímero de D-27) debe hacerse solo a través del puerto `DeviceGateway` de `devices`, y la lectura de la cola de ingreso solo a través de `NodeMessageSource` (D-01, RS-01).
- **R4.** El modelo de lenguaje debe usarse solo a través de `LanguageModelPort` de `assistant`; el proveedor, el identificador del modelo, la versión de la API y la URL base deben leerse del almacén de parámetros (SD-08). Cuando el proveedor no responde o se alcanza el tope, el sistema debe pasar al modo sin IA y seguir completo (INV-09, CP-36).
- **R5.** Cuando llega un mensaje del nodo, el sistema debe validar el sobre contra el esquema, rechazar el mensaje cuyo `node_id` no coincida con el *Thing* del tópico (INV-06), registrar el evento de forma idempotente y borrar el mensaje de la cola solo después de confirmar la transacción (RNF-08 (b)). El consumidor sondea con espera larga de 20 s, lotes de 10 y visibilidad de 60 s, con `maxReceiveCount` de 5 (D-05). Cuando falla una dependencia (la base no responde), el sistema debe abrir un interruptor de circuito y suspender el sondeo sin consumir recepciones, de modo que ningún mensaje llegue a la cola de fallidos por esa causa (PV-05: 0 perdidos y 0 en fallidos tras 30 min de base caída). Cuando un mensaje no supera la validación del esquema, el sistema debe registrarlo como rechazado con su motivo y no reintentarlo. Solo un fallo de procesamiento agota las 5 recepciones y pasa a fallidos (14 días, alarma con un mensaje).

**Identidad y sesiones (D-09)**
- **R6.** El ingreso debe usar OIDC de Google con código de autorización, PKCE, `state` y `nonce`; el servidor debe validar firma, `iss`, `aud`, `nonce`, vencimiento y `email_verified = true`, y aceptar la cuenta solo si `hd` está en la lista de dominios permitidos del servidor o el correo está en la lista de correos permitidos (SD-11; ambas listas las administra `admin`). Una cuenta que no cumple ninguna de las dos queda pendiente de aprobación o se rechaza según la configuración del entorno (D-09); el valor por defecto es rechazar [SUPUESTO] (paso 1: 03 D-09 «pendientes o se rechazan, según la configuración»; paso 3: DLT-027, aceptado, fija el rechazo por defecto). Un dominio enviado como parámetro de la petición debe ignorarse. Los *tokens* de Google no deben llegar al navegador ni conservarse: el núcleo los descarta tras validarlos (D-09).
- **R7.** La identidad debe anclarse al par (emisor, `sub`); el sistema no debe fusionar cuentas por correo.
- **R8.** La sesión debe ser opaca, en la *cookie* `__Host-session` (`HttpOnly`, `Secure`, `SameSite=Lax`, `Path=/`), guardada en `user_session` solo como *hash*; el identificador debe rotar al autenticar; la inactividad vence a las 8 h y el máximo absoluto es 7 días para `user` y 12 h para `operator` y `admin`; un usuario tiene como máximo 5 sesiones y la sexta cierra la más antigua; el planificador (D-16) purga las sesiones vencidas.
- **R9.** Toda petición que cambia estado debe llevar el *token* anti-CSRF y un `Origin` igual al dominio de la plataforma; si falta o no coincide, el sistema debe responder 403. Ninguna ruta GET debe cambiar estado (D-09). La API no debe habilitar CORS con credenciales.
- **R10.** El rol y los espacios asignados deben leerse de la base en cada petición, con caché local de 5 s como máximo invalidada por `NOTIFY`. Cuando un `admin` desactiva un usuario o cambia su rol, el sistema debe borrar todas sus sesiones (D-09); cuando retira un espacio a un operador, debe invalidar la caché de ese usuario. En ambos casos debe cerrar los flujos SSE afectados en ≤ 5 s [SUPUESTO; PV-07 (i) mide el tiempo de permanencia sin fijar un valor] (paso 1: 03 D-09 «Cierre y revocación»; paso 3: DLT-028, aceptado).
- **R11.** El rol `admin` debe exigir TOTP (RFC 6238) al ingresar y al ejecutar una acción sensible (D-09 fija usuarios y roles, clientes de API y topes de IA; se agregan como [SUPUESTO] dominios y correos permitidos, *webhooks*, cuarentena manual, despliegue de flota y volcado) (paso 3: DLT-028, aceptado); la revalidación vale 10 min [SUPUESTO] (pasos 1 y 2: 03 D-09 y OWASP ASVS 5.0, R-112; paso 3: DLT-028, aceptado). El secreto se guarda cifrado con una clave del almacén de parámetros; un código ya usado se rechaza; 5 fallos seguidos bloquean el factor 15 min y emiten una alerta al `admin` (D-09); se entregan 10 códigos de recuperación guardados como *hash*.
- **R12.** **Administrador semilla.** Cuando no existe ningún `admin` activo y alguien ingresa con un correo verificado igual al parámetro `identity/seed-admin-email` del entorno, el sistema debe crear la cuenta ligada a su (emisor, `sub`) con rol `admin`, exigir el enrolamiento TOTP antes de cualquier otra acción y registrar el hecho en `audit_log`. Si ya existe un `admin` activo, el parámetro debe ignorarse. El proceso es idempotente y el parámetro puede borrarse después.
- **R13.** Solo un `admin` puede asignar los roles `operator` o `admin`; cualquier otro intento debe responder 403 y quedar auditado.

**Autorización (INV-05, DLT-017)**
- **R14.** Cada operación debe autorizarse en el servidor según la matriz de §2.5; cuando un rol pide un objeto fuera de su alcance, el sistema debe responder 403 con un error RFC 9457 en español claro, sin revelar si el objeto existe en otro espacio.
- **R15.** Toda ruta con identificador de objeto debe verificar que el objeto pertenece a un espacio asignado al solicitante (o al propio usuario cuando el objeto es personal) antes de leerlo o modificarlo.

**Perímetro y cabeceras (D-13, INV-14)**
- **R16.** La API solo debe alcanzarse a través de la CDN: el grupo de seguridad de la instancia admite 443 solo desde la lista de prefijos administrada de la CDN y el núcleo rechaza con 403 toda petición sin la cabecera secreta de origen vigente (se aceptan dos valores durante la rotación).
- **R17.** La base debe vivir en subredes privadas sin IP pública y admitir 5432 solo desde el grupo de seguridad de la instancia.
- **R18.** La instancia no debe admitir SSH (la administración usa Session Manager), debe exigir IMDSv2 con límite de saltos 1 y su rol IAM solo debe leer la ruta de parámetros del proyecto y entorno.
- **R19.** La CDN no debe almacenar en caché `/api/*`, `/auth/*` ni `/api/v1/stream` (ruta del flujo en vivo según CFL-023; 03 D-13 la llama `/stream`); el núcleo debe responder esas rutas con `Cache-Control: no-store`. Dos sesiones distintas que piden la misma URL autenticada deben recibir respuestas distintas, sin acierto de caché (PV-07 (j)).
- **R20.** Toda respuesta debe llevar las cabeceras de §2.6; TLS 1.2 como mínimo en la CDN.
- **R21.** La dirección del cliente debe tomarse de `CloudFront-Viewer-Address`; el *proxy* debe descartar `X-Forwarded-For` y cualquier valor entrante de esa cabecera que no venga de la CDN.

**Límites de tasa (RNF-13, INV-15)**
- **R22.** Cuando una clave (usuario, cliente de API o IP sin sesión) supera su cubo de fichas, el sistema debe responder 429 con `Retry-After` y un error RFC 9457; el estado del cubo vive en `rate_bucket` y es válido con N réplicas. Los valores son los de §2.7.
- **R23.** 50 usuarios con sesión detrás de una misma IP no deben recibir 429 por la IP, y un `X-Forwarded-For` falsificado no debe alterar el límite ni la auditoría (PV-07 (c)).
- **R24.** Todo consumo variable (IA, correo, vistas instantáneas, *webhooks*, ingreso por nodo) debe tener tope y corte (INV-15).

**Infraestructura como código (D-12, D-13, D-14, D-20)**
- **R25.** La IaC debe dividirse en `bootstrap`, `persistent` y `environment` (06 §10), parametrizada por entorno (`prod`, `test`); los nombres siguen `tesis-spazia-<env>-<recurso>` sin la región (única excepción: `bootstrap` usa `shared` como `<env>` porque su estado y su rol de la CI sirven a `prod` y `test` a la vez), con etiquetas `project=tesis-spazia`, `env` y `spazia:protected=true` en todo recurso con datos.
- **R26.** La región debe ser una variable con valor por defecto `us-east-1`; el certificado de la CDN y la regla de filtrado se crean siempre en `us-east-1`.
- **R27.** La CDN debe usar el modo de precio `pay_as_you_go` por defecto, con `flat` como valor permitido (DLT-003); la regla de filtrado debe poder activarse o desactivarse por variable.
- **R28.** El conjunto `environment` debe poder apagarse (destruirse) y recrearse por variable sin perder datos: antes de destruir la base se toma una instantánea final y la recreación restaura desde ella (D-14, INV-13). `db_mode = container` activa la contingencia P1 y `db_multi_az = true` el perfil P3.
- **R29.** La red debe tener 2 subredes públicas y 2 privadas en 2 zonas, sin NAT ni API Gateway, con un punto de enlace de pasarela para S3 y sin puntos de enlace de interfaz (D-13).
- **R30.** La deriva debe detectarse con `tofu plan -detailed-exitcode` (06 §10).
- **R31.** Deben existir las alarmas mínimas de DLT-020: edad del mensaje más antiguo de la cola de ingreso, cola de fallidos no vacía, `IncomingBytes`, `CPUCreditBalance`, silencio de la sonda externa y presupuestos. Los umbrales salen de los maestros (cola de fallidos con un mensaje, D-05; edad de la cola de 5 min, señal de D-14) o se miden en PV-03 y PV-06; los demás quedan sin valor por defecto (DLT-020). Los presupuestos al 50, 80 y 100 % con alerta por correo los crea el tesista en AA-01 (06 §10); como DLT-020 (posterior y aceptado) los cuenta entre las alarmas mínimas de la IaC, `persistent` los adopta con bloques `import` en LOTE-F0-07, sin crear duplicados.

**Reversión y restauración (F1)**
- **R32.** Cuando una versión nueva del núcleo no pasa la verificación de salud en 5 min, el sistema debe volver a la imagen anterior por su resumen (*digest*) en ≤ 10 min sin intervención (§2.8).
- **R33.** Cuando un artefacto del agente o del modelo no coincide con su SHA-256, el nodo debe rechazarlo; cuando la versión nueva no publica en el plazo de salud, el nodo debe volver a la anterior en ≤ 5 min; cuando falla el 10 % o más de un grupo, el *Job* debe abortarse (INV-12, FE-57, CP-38).
- **R34.** La base debe recuperarse con RPO ≤ 5 min y RTO ≤ 30 min, ensayado (RNF-08 (a), CP-30); destruir la instancia no debe perder datos ni configuración (INV-13, PV-05, CP-32).
- **R35.** La web debe servirse con las cabeceras de §2.6 desde una política de cabeceras de respuesta de la CDN; el guion en línea previo al pintado se admite solo por su *hash* SHA-256, calculado en la construcción desde un archivo único de la política, y la construcción debe fallar si el *hash* no coincide (RNF-13; SPEC-004).
- **R36.** El estado de los tres conjuntos debe vivir en un depósito S3 con versiones, cifrado, sin acceso público, con TLS obligatorio y bloqueo nativo (`use_lockfile`), y el límite de permisos debe negar el borrado del depósito, de sus versiones y de los archivos de estado (06 §10, D-20).
- **R37.** La CI debe autenticarse por OIDC sin claves estáticas con el formato numérico de `sub`: un rol de despliegue solo para `main` y un rol de solo lectura para `plan` en PR y la deriva diaria (03 §8; 06 apoyo paso 15).

### Criterios de aceptación
- **Dado** un `operator` asignado al espacio A, **cuando** pide el tablero, una alerta o una reserva del espacio B, **entonces** recibe 403 RFC 9457 y el intento queda auditado (R14, R15; PV-07 (a)).
- **Dado** que no hay `admin` activo, **cuando** ingresa el correo semilla verificado, **entonces** obtiene `admin`, no puede actuar hasta enrolar TOTP y el hecho queda en `audit_log`; **dado** que ya hay un `admin`, **cuando** ingresa el mismo correo, **entonces** queda como `user` o es rechazado según las listas (R12).
- **Dado** un *token* con `email_verified = false`, `nonce` distinto o `hd` fuera de la lista, **cuando** llega al *callback*, **entonces** no se crea sesión (R6; PV-07 (i), CP-28).
- **Dado** un operador con sesión y flujo SSE abiertos, **cuando** el `admin` le retira el espacio, **entonces** el flujo se cierra en ≤ 5 s [SUPUESTO] (paso 1: 03 D-09; paso 3: DLT-028, aceptado) y la siguiente petición a ese espacio da 403 (R10).
- **Dada** una petición directa a la IP o al registro de origen sin la cabecera secreta, **cuando** llega, **entonces** no hay conexión o el núcleo responde 403 (R16; PV-07 (h)).
- **Dado** el plan de `environment` con `power_on = false`, **cuando** se aplica y luego se vuelve a `true`, **entonces** los datos de la base y la configuración están intactos (R28; CP-32).
- **Dado** el código de la IaC, **cuando** se ejecutan `tofu fmt -check` y `tofu validate` en los tres conjuntos, **entonces** ambos terminan sin error (R25 a R27).

### Fuera de alcance
- El catálogo de rutas, esquemas y eventos con sus cargas: SPEC-002 (contratos).
- El código de los recursos de la IaC y su `apply`: F1, salvo en LOTE-F0-07 el `bootstrap` con el depósito del estado (AA-18 y AA-19), el `import` del presupuesto en `persistent` y la política de cabeceras de `environment` como código validado sin aplicar.
- Las políticas IAM e IoT escritas como código: F1 (SD-12).
- Las sesiones de prueba por rol para las pruebas de extremo a extremo: F2 (SD-11).

## 2. Diseño

### 2.1 Contratos
No cambia contratos. Fija para SPEC-002: errores RFC 9457 en todas las rutas; 401 sin sesión, 403 fuera de alcance o sin CSRF, 429 con `Retry-After`; cabeceras de §2.6; rutas del asistente con mensaje por POST y respuesta por SSE (SD-03).

### 2.2 Módulos y puertos externos
Mapa completo en [modules.md](../architecture/modules.md). Puertos:

| Puerto | Módulo | Adaptador inicial | Alternativa por configuración | Decisión |
|---|---|---|---|---|
| `DeviceGateway` | `devices` | IoT Core (estado `config`, órdenes, *Jobs*, certificados, cliente efímero MQTT sobre WebSocket SigV4 ≤ 30 s) | Simulado para pruebas locales | D-01, D-07, D-27; RS-01 |
| `NodeMessageSource` | `devices` | Cola SQS con sondeo largo y cola de fallidos (14 días) | Cola local en contenedor | D-01, SD-07 |
| `LanguageModelPort` | `assistant` | API directa del proveedor elegido en D-10 | Ruta alterna administrada y segundo proveedor (D-10); modo sin IA | D-10, INV-09, SD-08 |
| `IdentityProvider` | `identity` | Google OIDC | Lista de proveedores configurable; enlace mágico desactivado por defecto | D-09 |
| `NotificationChannel` | `notification` | Correo transaccional, plataforma | SES al crecer; Telegram (FE-37) | D-17, D-14 |
| `WebhookTransport` | `integration` | HTTP saliente con HMAC-SHA256 | — | D-16, D-23 |
| `ParameterStore` | `shared` | Almacén de parámetros de la nube | Archivo local cifrado en desarrollo | D-13, RS-12 |
| `ObjectStorage` | `shared` | S3 con URL prefirmadas de corta duración | Contenedor compatible en local | D-04 (e) |

### 2.3 Datos y migraciones
Sin tablas nuevas en F0. Usa `app_user`, `space_assignment`, `user_session`, `totp_factor` (`identity`), `rate_bucket`, `app_log` (`shared`) y `audit_log` (`audit`) de SPEC-001. El administrador semilla no crea filas por migración: se crea en el primer ingreso (R12). R6 necesita en F2 dos listas administradas por `admin` (SD-11): la de dominios, en la tabla `allowed_domain` de `identity` (data-model §9, FE-83), y la de correos, que no tiene tabla prevista; se propone `allowed_email` en `identity`, F2 [SUPUESTO] (paso 1: SD-11; paso 3: DLT-027, aceptado), con migración aditiva. Las encuestas de FE-38 figuran en `operations` en data-model §9, pero 06 §3 asigna «encuestas» a `notification`: rige 06 §3, y data-model §9 debe corregirse.

### 2.4 Eventos
Los publicados y consumidos por módulo están en modules.md §2. Las entregas entre módulos usan el registro de publicaciones del marco, de modo que una alerta se confirma antes de notificarse (INV-10). El ingreso del nodo no usa eventos: `devices` llama al `NodeMessageHandler` del tipo dentro de la misma transacción (modules.md §4).

### 2.5 Seguridad por rol y espacio
Matriz vigente: 02 §3.2 con DLT-017. ✔ permitido; ◐ acotado al alcance indicado; — no. «Sus espacios» y «sus nodos» se evalúan contra `space_assignment` y `node_assignment` vigentes en el servidor. El actor «S» del catálogo es un proceso del sistema, no un rol (SD-10). Las identidades técnicas `device` (certificado X.509 por nodo, política IoT de su *Thing*) y `service` (rol IAM del núcleo) no usan sesión web.

| Operación | Sin sesión | `user` | `operator` | `admin` |
|---|---|---|---|---|
| Ver panel, mapa, condición, ocupación y recomendaciones | — | ✔ | ✔ | ✔ |
| Vista multi-espacio y comparación | — | ✔ | ✔ (asignados) | ✔ |
| Crear y cancelar reservas propias | — | ✔ | ✔ | ✔ |
| Ver reservas de otros con datos personales | — | — | ◐ sus espacios | ✔ |
| Eventos, cierres, mantenimientos y política de reservas | — | — | ✔ sus espacios | ✔ |
| Reconocer, silenciar y cerrar alertas; editar reglas y umbrales | — | — | ✔ sus espacios | ✔ |
| Reglas de destinatarios de alertas | — | — | ✔ sus espacios | ✔ |
| Editar textos de recomendaciones | — | — | ✔ sus espacios | ✔ |
| Avisos, boletín y tablero de bienvenida | — | ◐ solo leer | ✔ sus espacios | ✔ |
| Reportes bajo demanda y programados (FE-73) | — | — | ✔ sus espacios | ✔ |
| Tareas programadas: informe, boletín, aviso y orden a nodos | — | — | ◐ sus espacios | ✔ |
| Tareas programadas: depuración, volcado, recálculo, vencimiento de certificados | — | — | — | ✔ |
| Consola del nodo: configuración, órdenes, pantalla y sonido | — | — | ✔ sus nodos | ✔ |
| Modos operativos del nodo (FE-59) | — | — | ✔ sus nodos | ✔ |
| Vista instantánea censurada, sin descarga | — | — | ✔ sus nodos, con cuota por operador y espacio | ✔ |
| Imagen de configuración y edición versionada de zonas (FE-66) | — | — | — | ✔ |
| Polígonos, ubicación del nodo y fotos del espacio | — | — | ✔ sus espacios | ✔ |
| Registrar y aprobar modelos de detección | — | — | — | ✔ |
| Desplegar o revertir un modelo aprobado | — | — | ✔ sus nodos | ✔ |
| Trabajos de flota y actualización del agente por etapas (FE-57) | — | — | — | ✔ |
| Tablero de tareas de operadores | — | — | ◐ sus espacios | ✔ |
| Encuestas breves (FE-38) | — | ◐ responder | ◐ crear en sus espacios | ✔ crear |
| Canal Telegram para alertas (FE-37) | — | — | ◐ vincular su propia cuenta | — |
| Asistente con IA | — | ◐ cuota diaria (5 por defecto, 3 a 10) y solo T-01 a T-07 y T-19 | ✔ con presupuesto, datos de sus espacios | ✔ con presupuesto |
| Usuarios, roles, dominios y asignación a espacios | — | — | — | ✔ (TOTP) |
| Alta de espacios y nodos | — | — | — | ✔ |
| Configuración y topes de la IA | — | — | — | ✔ (TOTP) |
| Clientes de API y *webhooks* | — | — | — | ✔ (TOTP) |
| Auditoría, logs de aplicación y costos | — | — | ◐ logs de aplicación de sus espacios | ✔ |
| Exportar o eliminar mis datos (ARCO) | — | ✔ propios | ✔ propios | ✔ propios |

«✔ sus espacios» y «✔ sus nodos» conservan la notación de 02 §3.2; «Tablero de tareas» pasa a ◐ y «Reportes» deja de estar abierto a `user`, como fija DLT-017, que además exige que cada ◐ declare su alcance. Fuera de la matriz, la API pública (`/api/public/v1`) solo admite claves de cliente con su alcance y cuota, y responde datos agregados sin datos personales.

### 2.6 Cabeceras y controles ASVS 5.0 nivel 2

| Cabecera | Valor | Dónde |
|---|---|---|
| `Strict-Transport-Security` | `max-age=31536000; includeSubDomains` | CDN (política de cabeceras de respuesta) y núcleo |
| `Content-Security-Policy` | `default-src 'self'; script-src 'self' 'sha256-<hash del guion previo al pintado>'; style-src 'self'; img-src 'self' data: blob: <teselas del mapa>; connect-src 'self'; font-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'` | CDN para la web; núcleo para la API |
| `X-Content-Type-Options` | `nosniff` | ambos |
| `Referrer-Policy` | `strict-origin-when-cross-origin` | ambos |
| `Permissions-Policy` | `camera=(), microphone=(), geolocation=(self)` | ambos |
| `Cross-Origin-Opener-Policy` | `same-origin` | ambos |
| `Cross-Origin-Resource-Policy` | `same-origin` | ambos |
| `Cache-Control` | `no-store` en `/api/*`, `/auth/*` y `/api/v1/stream` | núcleo |

Controles ASVS seleccionados para PV-07 (d): sesión (R8 a R11), validación de entradas contra el esquema del contrato con rechazo de campos desconocidos, codificación de salida en la web, errores sin detalle interno (RFC 9457 sin trazas), cabeceras de esta tabla, CORS restringido (R9), claves de API guardadas como *hash* con prefijo visible, *webhooks* firmados con HMAC-SHA256 y defensa SSRF (solo `https`, rangos privados, de enlace local y de metadatos bloqueados tras resolver el DNS, sin seguir redirecciones). Marcos de referencia: OWASP Top 10:2025, API Security Top 10 2023, Top 10 for LLM Applications 2025, SLSA 1.2 y SBOM CycloneDX 1.7 (03 §8).

### 2.7 Límites de tasa
Tres capas (03 D-13): borde por IP, aplicación por clave y asistente por cuota y tope.

| Capa | Clave | Valor por defecto | Respuesta | Fuente |
|---|---|---|---|---|
| Borde (regla de tasa general) | IP | 2000 peticiones / 5 min | bloqueo en el borde | 03 D-13 |
| Borde (regla estricta) | IP en `/auth/*` (`/auth/login`, `/auth/callback`), `/api/v1/auth/*` (TOTP y sesiones) y `/api/public/*` | 300 peticiones / 5 min | bloqueo en el borde | 03 D-13 |
| Aplicación, lectura | usuario | 120 / min, ráfaga 60 | 429 + `Retry-After` | [SUPUESTO] (pasos 1 y 2: 03 D-13 y RNF-13; RFC 6585; paso 3: DLT-028, aceptado) |
| Aplicación, escritura | usuario | 30 / min | 429 | [SUPUESTO] (paso 1: 03 D-13 y RNF-13; paso 3: DLT-028, aceptado) |
| Aplicación, reservas | usuario | 10 / min | 429 | 03 D-13 (límite menor); valor [SUPUESTO] (paso 1: 03 D-13; paso 3: DLT-028, aceptado) |
| Aplicación, órdenes al nodo | usuario y nodo | 10 / min por usuario; 30 / min por nodo | 429 | 03 D-13 (límite menor); valor [SUPUESTO] (paso 1: 03 D-13; paso 3: DLT-028, aceptado) |
| Aplicación, sin sesión | IP | 150 / min (≥ 2 peticiones de ingreso × 50 usuarios) | 429 | PV-07 (c); valor [SUPUESTO] (paso 1: 04 PV-07 (c); paso 3: DLT-028, aceptado) |
| API pública | clave de cliente | 60 / min y 10 000 / día | 429 | [SUPUESTO] (pasos 1 y 2: 03 D-23, cuotas; OWASP API Security Top 10 2023 API4, R-909; paso 3: DLT-028, aceptado) |
| Ingreso del nodo | nodo | 5 mensajes / s sostenidos; 100 / s durante 10 s → cuarentena automática (≤ 1 por hora; la segunda exige `admin`) | descarte contado y alerta | D-05, PV-07 (k); valores [SUPUESTO] (paso 1: 03 D-05 y PV-07 (k); 100/s es el tope de IoT Core por conexión, R-469; paso 3: DLT-028, aceptado) |
| Asistente | usuario y espacio | `user` 5 preguntas / día (3 a 10); 0,70 USD por espacio y mes; 4 llamadas por paso y 3 pasos | modo sin IA al tope | D-10, D-14 |

### 2.8 Reversión (INV-12) y restauración (RNF-08), reglas para F1

**Núcleo.** La CI publica la imagen y la identifica por su resumen; el parámetro `core/image/current` guarda el resumen vigente y `core/image/previous` el anterior. En `main`, la CI despliega con la renovación de la instancia del grupo de autoescalado (06 §10); la instancia nueva lee `current` y arranca ese resumen; si la comprobación de salud (`/api/v1/health`, ruta [SUPUESTO] (paso 2: SPEC-002, RFC 9110): los maestros piden el `HEALTHCHECK` del contenedor y la comprobación de salud tras activar sin fijar la ruta; SD-13, 03 §9) no responde listo en 5 min, el vigilante de systemd restaura `previous` y reinicia (≤ 10 min en total). Las migraciones de base son solo aditivas (expandir y luego contraer en una versión posterior), de modo que la imagen anterior funciona con el esquema nuevo y la reversión nunca toca la base.

**Nodo.** Cada artefacto (agente o modelo) llega por URL prefirmada de corta duración con su SHA-256; el nodo lo verifica antes de instalar, lo escribe en el directorio de versión inactivo (dos directorios), cambia el enlace y espera la primera publicación válida dentro del plazo de salud; si no llega, vuelve al directorio anterior en ≤ 5 min y reporta el fallo. Los *Jobs* de flota avanzan por etapas (un nodo canario y luego el resto) y se abortan si falla el 10 % o más del grupo (FE-57).

**IaC.** El estado remoto tiene versiones y bloqueo; todo cambio se revisa con `tofu plan`; los recursos etiquetados `spazia:protected=true` llevan protección contra destrucción, salvo la base del conjunto efímero, que toma instantánea final antes de destruirse (R28).

**Restauración.** RPO ≤ 5 min con la recuperación a un punto en el tiempo de la base (7 días). RTO ≤ 30 min: la IaC crea una base nueva desde el punto elegido (`db_restore_time`) o desde una instantánea (`db_restore_snapshot_identifier`), se actualiza el parámetro de conexión y se reinicia el contenedor. Mientras tanto la cola retiene los mensajes (14 días), por lo que el ingreso no pierde ninguno. Respaldos adicionales: volcado lógico semanal en S3 (se conservan 4) y, durante el piloto, volcado diario fuera de la cuenta (D-04 (e)). El ensayo (CP-30) se hace en el entorno `test` con datos sintéticos y debe caber en 30 min (DLT-022).

### 2.9 Red (D-13)

```mermaid
flowchart LR
  U[Navegador] -->|HTTPS| CF[CDN + regla de filtrado]
  CF -->|443 + cabecera secreta| EC2
  subgraph VPC
    subgraph Públicas[2 subredes públicas]
      EC2[Instancia del núcleo, grupo de 1]
    end
    subgraph Privadas[2 subredes privadas]
      RDS[(PostgreSQL)]
    end
    S3GW[Punto de enlace S3]
  end
  EC2 -->|5432| RDS
  EC2 -->|443 salida| SVC[IoT Core, SQS, parámetros, proveedores]
  EC2 --> S3GW
```

Grupo de la instancia: entrada 443 solo desde la lista de prefijos de la CDN; salida 443 a cualquier destino (riesgo aceptado en D-13, sin NAT ni puntos de enlace de interfaz) y 5432 al grupo de la base. Grupo de la base: entrada 5432 solo desde el grupo de la instancia; sin salida. Registro de origen en el DNS con TTL 60 s; certificado del origen renovado por ACME con validación DNS y guardado cifrado en el almacén de parámetros.

### 2.10 Observabilidad
Alarmas de R31 en `environment` (cola, CPU, `IncomingBytes`) y `persistent` (sonda); los presupuestos de AA-01, adoptados en `persistent` por `import` en LOTE-F0-07 (DLT-020). La sonda sintética usa el planificador de eventos y una función (D-16), corre cada minuto (D-19) fuera de la VPC y consulta la entrada pública a través de la CDN (D-13), que agrega la cabecera secreta: no hay ruta exenta y la función no conoce el secreto (INV-14); se crea en `persistent` con `probe_enabled`, para que no alarme mientras el entorno está apagado. Las comprobaciones de salud locales del contenedor usan el puerto de gestión en 127.0.0.1. `traceparent` viaja en el sobre de cada mensaje y en cada petición (DLT-020).

### 2.11 Parámetros por defecto

| Parámetro | Valor | Fuente |
|---|---|---|
| `region` | `us-east-1` | D-12 |
| `environment` | `prod` o `test` | 06 §10, SD-13 |
| `cdn_pricing_mode` | `pay_as_you_go` (`flat` permitido) | DLT-003 |
| `waf_enabled` | `true`; con la opción B de DLT-003 se mantiene solo si el presupuesto lo admite (+10,13 USD/mes con pago por uso [CALCULADO]) | D-13, DLT-003 |
| `waf_rate_limit_general` / `waf_rate_limit_strict` | 2000 / 300 por 5 min | D-13 |
| `power_on` | `true` en `prod`; `false` en modo local | D-14 |
| `db_mode` | `rds` (`container` = P1) | D-14 |
| `db_multi_az` | `false` (`true` = P3) | D-14 |
| `db_backup_retention_days` | 7 | D-04 (e) |
| `instance_type` | `t4g.small`, créditos `standard` | D-03, D-14 |
| `asg_min` = `asg_max` | 1 | D-03 |
| `vpc_cidr` | `10.40.0.0/16` | [SUPUESTO] (paso 2: RFC 1918 y documentación de Amazon VPC) |
| `az_count` | 2 | D-13 |
| `queue_retention_days` | 14 | SD-07 |
| `origin_dns_ttl` | 60 s | D-13 |
| Sesión: inactividad / absoluto `user` / absoluto `operator` y `admin` / máximo | 8 h / 7 d / 12 h / 5 | D-09 |
| TOTP: bloqueo / revalidación / códigos de recuperación | 5 fallos → 15 min / 10 min / 10 | D-09; revalidación [SUPUESTO] (pasos 1 y 2: 03 D-09; OWASP ASVS 5.0, R-112; paso 3: DLT-028, aceptado) |
| Caché de rol y espacios | ≤ 5 s | D-09 («pocos segundos»); valor [SUPUESTO] (paso 1: 03 D-09; paso 3: DLT-028, aceptado) |
| Vista instantánea: duración del cliente efímero / tamaño de imagen / vigencia de la vista | ≤ 30 s / ≤ 100 KB, nunca se guarda / 60 s | D-27 |
| Vista instantánea: cuota, motivo y aviso | 6 por hora y 20 por día por operador y espacio; motivo elegido de una lista cerrada; aviso al `admin` al superar la mitad de la cuota; auditoría de quién la pidió y por qué | D-27 (cuota [SUPUESTO de diseño] del maestro) (paso 1: 03 D-27, 6 por hora y 20 por día) |
| Límites de aplicación | tabla de §2.7 | §2.7 |

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| 1 | Declarar los 16 módulos con `allowedDependencies` y la prueba `ApplicationModules.verify()` | R1, R2 | CP-03 |
| 2 | Puertos `DeviceGateway`, `NodeMessageSource`, `LanguageModelPort`, `IdentityProvider` con adaptador simulado | R3, R4, R5 | contrato del puerto; CP-36 |
| 3 | Cadena de filtros de `shared`: cabeceras, `Origin`, CSRF, cabecera de origen, IP del cliente, RFC 9457 | R9, R16, R19 a R21 | PV-07 (d), (h), (j) |
| 4 | Cubos de fichas en `rate_bucket` | R22 a R24 | PV-07 (c) |
| 5 | Ingreso OIDC, sesión opaca y revocación con cierre de SSE | R6 a R10 | PV-07 (i), CP-28 |
| 6 | TOTP y administrador semilla | R11 a R13 | PV-07 (i) |
| 7 | Autorización por matriz y por objeto | R14, R15 | PV-07 (a) generada desde OpenAPI |
| 8 | Código de los recursos en `bootstrap`, `persistent` y `environment` (LOTE-F0-07: estado, OIDC, presupuesto y cabeceras; el resto en F1) | R25 a R31, R35 a R37 | `tofu validate`, `tofu plan -detailed-exitcode`; PV-07 (h); CP-32 |
| 9 | Reversión del núcleo y del nodo | R32, R33 | CP-38, PV-14 |
| 10 | Restauración y ensayo | R34 | CP-30, PV-05 |

## 4. Verificación

### Plan de QA por invariante

| Invariante | Requisitos | Prueba | Cuándo | Criterio |
|---|---|---|---|---|
| INV-05 | R10, R13 a R15 | PV-07 (a) matriz completa e intento por objeto generado desde OpenAPI; PV-07 (i); PV-08 (el asistente solo responde con datos de los espacios del usuario) | F2, F4 | 0 accesos indebidos |
| INV-06 | R5 | PV-07 (b): tópico, *Shadow* y vista de otro nodo; certificado revocado; clon | F1 | 0 publicaciones aceptadas fuera de ámbito |
| INV-09 | R4 | CP-36: proveedor inaccesible | F4 | plataforma completa en modo sin IA |
| INV-10 | §2.4 | prueba de integración: alerta confirmada antes del envío, con caída del canal; CP-11 (un aviso por episodio); CP-37 (correo caído y presupuesto diario agotado: alerta registrada y visible, reintento hasta 24 h) | F2, F3 | 0 notificaciones sin alerta confirmada |
| INV-12 | R32, R33 | CP-38 (artefacto alterado y versión que no arranca); PV-14; reversión del núcleo con imagen defectuosa | F1, F3 | rechazo del artefacto; vuelta a la anterior ≤ 5 min (nodo) y ≤ 10 min (núcleo) |
| INV-13 | R28, R34 | PV-05 (instancia terminada); CP-32 (entorno nuevo ≤ 30 min) | F1 | 0 datos perdidos |
| INV-14 | R16 a R19 | prueba del filtro de origen sobre la salud (F0); PV-07 (h) acceso directo al origen; PV-07 (j) caché de rutas autenticadas; escaneo de la base desde Internet | F1 | 0 respuestas útiles sin la CDN; base inalcanzable |
| INV-15 | R22 a R24 | PV-07 (c) ráfagas hasta 429; CP-33 (cuotas del asistente por rol); CP-39 (nodo a 100 mensajes/s: cuarentena, alarma y auditoría); tope de IA alcanzado; PV-12 (costo facturado frente al calculado) | F1, F2, F4 | límites aplicados en el 100 % de los casos |

### Comandos
- F0: `tofu fmt -check -recursive infra/tofu` y `tofu init -backend=false && tofu validate` en cada conjunto.
- F1 en adelante: `./mvnw test` con la verificación de módulos; pruebas de PV-07 en el entorno `test`; `tofu plan -detailed-exitcode` en la CI.

## 5. Antecedente en el prototipo
Según el diseño (03 §8 y lecciones registradas), el prototipo guardaba un *token* JWT en el navegador y usaba una clave estática de la nube; Spazia los reemplaza por la sesión opaca en *cookie* `__Host-` y por la federación OIDC de la CI y roles IAM sin claves. No se copia código.

## 6. Riesgos
- [SUPUESTO] (pasos 1 a 3: ver «Método de las decisiones de detalle»; valores en DLT-028, aceptado) Los valores de §2.7 marcados y el CIDR de la red; se ajustan con la prueba de carga sin relajar PV-07.
- [SUPUESTO] (paso 3: DLT-027, aceptado, para el administrador semilla; DLT-026, aceptado, para el mapa de módulos) Administrador semilla (R12) y contenido de `shared` (modules.md): no están en los maestros; se proponen como suplemento.
- La vista de componentes de 03 §6 dibuja la ingesta como cola → `telemetry` y agrupa menos módulos; este mapa conserva los 16 módulos de 06 §3 (que asigna a `devices` nodos, eventos y telemetría del nodo, y a `telemetry` la ingesta de lecturas y los agregados) y ubica la lectura de la cola en `devices`, que entrega a `telemetry` y `occupancy` por la interfaz `NodeMessageHandler` en la misma transacción, donde `telemetry` hace la ingesta de lecturas (modules.md §4). Motivo: la validación del *Thing* contra `node_id` (INV-06) y el registro idempotente de `node_event` (INV-02) son responsabilidad de la frontera con el borde. No cambia el QUÉ; se registra como suplemento propuesto.
- Salida 443 abierta desde la instancia: riesgo aceptado en D-13; mitigado por SSRF en *webhooks* y dependencias verificadas.
- `style-src 'self'` puede chocar con estilos en línea de componentes; si ocurre, se usa `style-src-attr` acotado y se registra.
- Pregunta abierta: dominio permitido del piloto ⟦COMPLETAR⟧ (acción del tesista).

## Método de las decisiones de detalle (AUD-F0-09)

Cada [SUPUESTO] y cada valor de §2.7 que lo lleve cita su paso de `procesos/diseno_detalle.md`: paso 1 = el maestro; paso 2 = documentación oficial con «Decisión:»; paso 3 = ADR o DLT; paso 4 = nunca contra una D-##. Solo anota; no cambia el fondo.

| Decisión de detalle | Paso | Decisión y motivo |
|---|---|---|
| Límites de aplicación: lectura 120/min, escritura 30/min, reservas 10/min, órdenes 10/min por usuario y 30/min por nodo | 1 y 2 | Decisión: valores iniciales. Motivo: D-13 fija el límite menor y RNF-13 exige límite por sujeto (paso 1); responder 429 con `Retry-After` es lo que define RFC 6585 (paso 2). Se ajustan con PV-07 sin relajarla. (pasos 1 y 2: 03 D-13, RNF-13, RFC 6585; paso 3: DLT-028, aceptado) |
| Sin sesión, por IP: 150/min | 1 | Decisión: 150/min. Motivo: PV-07 (c) pide soportar 50 usuarios con al menos 2 peticiones de ingreso cada uno. (paso 1: 04 PV-07 (c); paso 3: DLT-028, aceptado) |
| API pública: 60/min y 10 000/día por clave | 2 | Decisión: dos ventanas. Motivo: la corta frena ráfagas y la diaria acota el abuso, según OWASP API Security Top 10 2023 (API4). (paso 2: R-909, API4; paso 3: DLT-028, aceptado) |
| `vpc_cidr` `10.40.0.0/16` | 2 | Decisión: bloque privado de RFC 1918 con espacio para subredes. Motivo: la documentación de Amazon VPC recomienda un bloque amplio. Se ajusta si choca con otra red. (paso 2: RFC 1918; documentación de Amazon VPC) |
| Revalidación de TOTP a los 10 min | 1 y 2 | Decisión: 10 min. Motivo: D-09 exige TOTP en acciones sensibles (paso 1); ASVS 5.0 pide reautenticación reciente para ellas (paso 2). (pasos 1 y 2: 03 D-09; R-112; paso 3: DLT-028, aceptado) |
| Caché de rol y espacios ≤ 5 s | 1 | Decisión: 5 s con invalidación por `NOTIFY`. Motivo: D-09 dice «pocos segundos». (paso 1: 03 D-09 «Autorización»; paso 3: DLT-028, aceptado) |
| Flujo SSE cerrado en ≤ 5 s al retirar el espacio | 1 y 2 | Decisión: 5 s. Motivo: coincide con la caché de rol (D-09), así que el cierre cabe en su ventana de invalidación. (paso 1: 03 D-09 «Cierre y revocación»; paso 3: DLT-028, aceptado) |
| Administrador semilla (R12) y contenido de `shared` | 3 | Decisión: se propone como suplemento. Motivo: no están en los maestros; pasa por DLT si el tesista lo acepta. (paso 3: DLT-027 y DLT-026, aceptados el 2026-11-25, AA-21) |
