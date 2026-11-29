# Secuencias por flujo

Vistas de secuencia del nivel de componentes, con los módulos de [modules.md](modules.md). Fuentes: 03 §6 (flujos F-##), D-09, D-13, D-16, D-27; INV-05, INV-06, INV-10, INV-12; SPEC-003. Los nombres de participantes son módulos o servicios, no clases.

## S1 · Ingreso con Google (D-09, SPEC-003 R6 a R12)

```mermaid
sequenceDiagram
  autonumber
  actor U as Persona
  participant W as Web
  participant CF as CDN
  participant ID as identity
  participant G as Google OIDC
  participant DB as PostgreSQL
  participant AU as audit
  U->>W: Ingresar
  W->>CF: GET /auth/login
  CF->>ID: reenvía con cabecera de origen
  ID->>ID: genera state, nonce y verificador PKCE
  ID-->>U: 302 a Google (code_challenge, state, nonce)
  U->>G: autentica
  G-->>U: 302 /auth/callback?code&state
  U->>CF: GET /auth/callback
  CF->>ID: reenvía
  ID->>G: intercambia code + verificador
  G-->>ID: id_token
  ID->>ID: valida firma, iss, aud, nonce, exp, email_verified, hd ∈ lista del servidor
  Note over ID: Los tokens de Google se descartan: no llegan al navegador ni se guardan
  ID->>DB: busca (emisor, sub); crea o actualiza el usuario (o administrador semilla si no hay admin); lee rol y espacios
  alt dominio o correo no permitido, o cuenta desactivada
    ID-->>U: página «pendiente de aprobación» o rechazo, sin sesión
  else rol admin
    ID-->>U: pide código TOTP (o enrolamiento si es la primera vez)
    U->>ID: código TOTP
    ID->>DB: verifica, rechaza repetidos, bloqueo de 15 min con alerta tras 5 fallos
  end
  ID->>DB: guarda hash de sesión nueva (rota identificador; máx. 5)
  ID->>AU: registra ingreso
  ID-->>U: Set-Cookie __Host-session; 302 a la web
```

## S2 · Ingreso de un mensaje del nodo sin pérdida (INV-02, INV-06, RNF-08 (b))

```mermaid
sequenceDiagram
  autonumber
  participant N as Nodo
  participant IOT as IoT Core
  participant Q as Cola de ingreso
  participant DV as devices
  participant TE as telemetry / occupancy
  participant DB as PostgreSQL
  N->>IOT: MQTT TLS mutuo, tópico de su Thing
  IOT->>Q: regla de enrutamiento
  DV->>Q: sondeo largo (20 s, lotes de 10, visibilidad 60 s)
  Q-->>DV: mensaje
  DV->>DV: valida esquema y Thing del tópico = node_id
  alt esquema inválido o Thing distinto
    DV->>DB: registra rechazado con motivo (sin reintento)
    DV->>Q: borra el mensaje
  else base no disponible
    DV->>DV: abre el interruptor de circuito y suspende el sondeo
    Note over DV,Q: El mensaje no consume recepciones: vuelve visible y espera en la cola (PV-05: 0 en fallidos)
  else válido
    DV->>DB: BEGIN; node_event ON CONFLICT (node_id, msg_id)
    DV->>TE: NodeMessageHandler (misma transacción)
    TE->>DB: inserción idempotente; space_state; NOTIFY
    DV->>DB: COMMIT
    DV->>Q: borra el mensaje
  end
  Note over DV,Q: Solo un fallo de procesamiento agota 5 recepciones y pasa a la cola de fallidos (14 días, alarma con un mensaje)
```

## S3 · Alerta confirmada antes de notificar (INV-10)

```mermaid
sequenceDiagram
  autonumber
  participant TE as telemetry
  participant AL as alerting
  participant DB as PostgreSQL
  participant NO as notification
  participant CH as Canal
  participant SH as shared.LiveStreams
  TE-->>AL: SpaceStateChanged (tras confirmar)
  AL->>DB: evalúa reglas; inserta alert + registro de publicación (una transacción)
  AL->>DB: NOTIFY {space_id, kind}
  DB-->>SH: aviso; emite a flujos SSE del espacio
  AL-->>NO: AlertRaised (entregado tras COMMIT; reintento por el registro)
  NO->>DB: notification por (destinatario, canal), única por alerta
  NO->>CH: envío con reintentos
```

## S4 · Revocación con cierre del flujo en vivo (D-09, PV-07 (i))

```mermaid
sequenceDiagram
  autonumber
  actor A as admin
  participant ID as identity
  participant DB as PostgreSQL
  participant SH as shared.LiveStreams
  participant AU as audit
  A->>ID: retira espacio, cambia el rol o desactiva la cuenta (TOTP vigente)
  ID->>DB: borra space_assignment o actualiza el rol; borra las sesiones del usuario si cambia el rol o se desactiva la cuenta; NOTIFY de caché
  ID->>SH: closeSpace(usuario, espacio) o closeUser(usuario)
  ID->>AU: registra
  SH-->>SH: cierra flujos SSE afectados
```

## S5 · Despliegue y reversión del núcleo (INV-12, INV-13; SPEC-003 §2.8)

```mermaid
sequenceDiagram
  autonumber
  participant CI as CI
  participant ECR as Registro de imágenes
  participant PS as Almacén de parámetros
  participant EC2 as Instancia
  participant SD as Vigilante systemd
  CI->>ECR: publica imagen (resumen)
  CI->>PS: previous := current; current := resumen nuevo
  CI->>EC2: renovación de la instancia del grupo de autoescalado (06 §10)
  EC2->>PS: lee current al arrancar
  EC2->>ECR: descarga por resumen; arranca
  SD->>EC2: comprobación de salud (/api/v1/health [SUPUESTO]) durante 5 min
  alt sano
    SD-->>CI: despliegue correcto
  else no sano
    SD->>PS: lee previous
    SD->>EC2: arranca previous (≤ 10 min en total)
    SD-->>CI: reversión registrada
  end
```

## S6 · Despliegue y reversión en el nodo (F-07, INV-12, FE-57 solo `admin`)

```mermaid
sequenceDiagram
  autonumber
  actor A as admin
  participant DV as devices
  participant IOT as IoT Core Jobs
  participant N as Nodo
  A->>DV: desplegar versión aprobada (FE-57, solo admin, TOTP vigente)
  DV->>IOT: Job por etapas: canario, luego resto; aborto si falla ≥ 10 %
  IOT->>N: documento del Job (URL prefirmada + SHA-256)
  N->>N: descarga y verifica SHA-256 (rechaza si no coincide)
  N->>N: instala en directorio inactivo y cambia enlace
  alt publica dentro del plazo de salud
    N->>IOT: Job SUCCEEDED
  else no publica
    N->>N: vuelve al directorio anterior (≤ 5 min)
    N->>IOT: Job FAILED
  end
  IOT-->>DV: progreso; DeploymentRolledBack si corresponde
```

## S7 · Restauración de la base (RNF-08 (a), CP-30)

```mermaid
sequenceDiagram
  autonumber
  participant OP as Tesista
  participant TF as IaC environment
  participant RDS as Base nueva
  participant PS as Almacén de parámetros
  participant EC2 as Instancia
  participant Q as Cola de ingreso
  OP->>TF: plan con db_restore_time o db_restore_snapshot_identifier
  TF->>RDS: crea desde el punto elegido (RPO ≤ 5 min)
  TF->>PS: actualiza parámetro de conexión
  OP->>EC2: reinicia contenedor
  EC2->>Q: reanuda el consumo; los mensajes retenidos se procesan
  Note over OP,EC2: RTO ≤ 30 min medido desde la decisión hasta /api/v1/health sano
```

## S8 · Zonas por *Shadow* y validación por la ingesta (ADR-0024; FE-66, FE-69, INV-01, INV-02, INV-06)

```mermaid
sequenceDiagram
  autonumber
  participant AD as Administrador
  participant SP as space
  participant DV as devices
  participant IOT as IoT Core
  participant N as Nodo
  participant Q as Cola de ingreso
  participant OC as occupancy
  AD->>SP: createZoneVersion (ZoneTargets: ¿el nodo cuenta?)
  SP-->>DV: ZoneSetPublished(space, version)
  DV->>IOT: Shadow zones · desired = zone-set/1 (≤ 7 680 B)
  DV->>IOT: Shadow config · vision.zones_version = version
  IOT-->>N: delta de zones y de config
  N->>N: valida y guarda el conjunto; cuenta con la versión pedida
  N->>IOT: reported {zones_version}
  Note over N: run_validation_capture → partes de ≤ 60 muestras por la cola local
  N->>Q: v1/{node_id}/validation (part k de n, msg_id)
  Q->>DV: ValidationMessageHandler: orden propia del nodo, idempotente por msg_id
  DV-->>OC: ValidationResultReceived (misma transacción)
  OC->>OC: validation_session_part (session_id, part); con n partes → captured
```

## S9 · Liberación por ausencia y oferta a la lista de espera (SPEC-025 R9, R14 a R16; FE-05, FE-06, INV-03, INV-04; DPR-084, DPR-091)

```mermaid
sequenceDiagram
  autonumber
  participant SC as scheduling
  participant BK as booking
  participant OC as occupancy :: query
  participant DB as Base de datos
  participant NT as notification
  participant U as Persona en espera
  SC->>BK: no_show_release (FOR UPDATE SKIP LOCKED, D-16)
  BK->>DB: reservas confirmed sin check-in con max(inicio, creación) + margen vencido
  BK->>OC: spaceCountsPerMinute(espacio, margen)
  alt check-in obligatorio sin llegada, o mediana < 1 con ≥ 2 capturas
    BK->>DB: reservation → released (released_at, no_show); calendar_slot liberado
    BK-->>NT: ReservationReleased (outbox, aviso sin culpa)
    BK->>DB: primera entrada waiting → offered, vence min(ahora + minutos, fin) (DPR-084)
    BK-->>NT: WaitlistOfferIssued (outbox)
    NT-->>U: aviso de la oferta
    U->>BK: acceptWaitlistOffer
    BK->>DB: misma inserción que una reserva normal (ex_calendar_slot_overlap, INV-04)
  else sin medición válida y sin check-in obligatorio
    BK->>BK: no libera (INV-03)
  end
```

La secuencia muestra que la liberación nunca crea una segunda vía de escritura: la oferta aceptada vuelve a pasar por la política y la exclusión, y los avisos salen de hechos ya confirmados.

## S10 · De la incidencia a la tarea cerrada y su escalamiento (SPEC-029; FE-20, FE-21, FE-24, INV-05)

```mermaid
sequenceDiagram
  actor U as Persona
  actor O as Operador
  participant OP as operations
  participant N as notification
  participant S as scheduling
  U->>OP: reporta incidencia (solo texto)
  OP-->>N: IncidentReported
  N-->>O: aviso en la bandeja
  O->>OP: crea tarea desde la incidencia
  OP->>OP: incidencia en curso, historial y auditoría
  S->>OP: work_item_escalation (cada 15 min)
  opt tarea vencida
    OP-->>N: WorkItemOverdue (responsable y, 24 h después, administradores)
  end
  O->>OP: cierra la tarea con la lista completa
  OP->>OP: incidencia resuelta
```

La secuencia muestra que los avisos salen por eventos, de modo que `operations` no depende de `notification`.
