# C4 · Nivel 3: componentes del núcleo

Muestra los 16 módulos del monolito modular, sus responsabilidades y las dependencias permitidas. Las flechas indican «usa» o «publica eventos para». La verificación de módulos corre en cada compilación: impide ciclos y accesos a clases internas de otro módulo.

**Fuentes de diseño.** Documento 03 §6 «Vista de componentes del núcleo»; 06 §3 «Módulos del núcleo»; D-02 (monolito modular), D-05 (cuarentena de nodo en el núcleo), D-10 (puerto de modelo), D-16 (planificador propio), D-17 (puerto de notificación), D-23 (API pública), D-24 (tareas de operadores), D-27 (vistas de la cámara); INV-01, INV-09, INV-10. Paquete raíz: `pe.edu.pucp.tesis.spazia`.

```mermaid
flowchart TB
  classDef mod fill:#d3f9d8,stroke:#2b8a3e,color:#000
  classDef pend fill:#d3f9d8,stroke:#2b8a3e,color:#000,stroke-dasharray:5 5
  classDef ext fill:#ffe8cc,stroke:#d9480f,color:#000
  classDef prov fill:#e9ecef,stroke:#495057,color:#000
  classDef web fill:#d0ebff,stroke:#1c7ed6,color:#000

  WEB["Web React + API REST + flujo en vivo"]:::web
  EXT["Sistemas externos"]:::prov
  subgraph CORE["Núcleo Spazia (Spring Modulith)"]
    ID["identity<br/>usuarios, roles, alcance"]:::mod
    SP["space<br/>espacios, zonas, geografía, fotos"]:::mod
    DV["devices<br/>nodos, configuración, órdenes, eventos, vistas, modelos"]:::mod
    TL["telemetry<br/>ingesta, lecturas, agregados"]:::mod
    OC["occupancy<br/>nivel con histéresis"]:::mod
    AL["alerting<br/>reglas y ciclo de vida"]:::mod
    RC["recommendation<br/>reglas con norma, textos"]:::mod
    BK["booking<br/>reservas, eventos, cierres, mantenimientos"]:::mod
    NT["notification<br/>destinatarios, canales, avisos, presupuesto diario"]:::mod
    RP["reporting<br/>indicadores, reportes, exportación"]:::mod
    SC["scheduling<br/>tareas programadas"]:::mod
    AS["assistant<br/>asistente con herramientas"]:::mod
    OP["operations<br/>tareas de operadores, incidencias"]:::mod
    IN["integration<br/>API pública y webhooks<br/>dependencias pendientes de F0"]:::pend
    AU["audit<br/>auditoría y registros de aplicación<br/>todos los módulos escriben aquí"]:::mod
    SH["shared<br/>contenido pendiente de F0"]:::pend
  end
  SQS["SQS"]:::ext
  IOT["IoT Core"]:::ext
  DB["PostgreSQL (RDS)"]:::ext
  LLM["Modelo de lenguaje"]:::prov
  MAIL["Proveedor de correo"]:::prov

  WEB --> ID
  WEB --> SP & BK & RP & AS & DV & AL
  EXT -->|"API pública con claves"| IN
  SQS --> TL
  TL --> OC
  TL -->|"evento lectura"| AL
  OC -->|"evento nivel"| AL
  AL -->|"evento alerta"| NT
  AL --> RC
  BK -->|"evento cierre"| NT
  SC --> RP & NT & DV
  NT -->|"adaptador"| MAIL
  NT -->|"orden de pantalla y sonido"| DV
  DV -->|"HTTPS: Shadow, órdenes, Jobs<br/>WebSocket efímero: vistas"| IOT
  TL -->|"cuarentena de nodo por tasa"| DV
  AS -->|"herramientas = servicios de aplicación"| RP & SP & BK & AL & DV
  AS -->|"puerto de modelo"| LLM
  OP --> AL
  CORE --> DB
```

Los nodos con borde discontinuo son módulos que el diseño nombra en 06 §3 pero cuyo contenido o dependencias aún no se especifican.

## Módulos

| Módulo | Responsabilidad | Fuente |
|---|---|---|
| `space` | Espacios, zonas, geografía y fotos | 06 §3, D-22 |
| `devices` | Nodos, configuración, órdenes, eventos, vistas de la cámara, modelos y despliegues; concentra las tres vías hacia el nodo y la cuarentena de un nodo desbocado | 06 §3, D-05, D-07, D-27 |
| `telemetry` | Ingesta desde la cola, lecturas y agregados; depende solo de la cola | 06 §3, D-05 |
| `occupancy` | Nivel de ocupación con histéresis | 03 §6 |
| `alerting` | Reglas y ciclo de vida de las alertas | 03 §6 |
| `recommendation` | Recomendaciones por reglas con norma y sus textos | 03 §6 |
| `booking` | Reservas, eventos, cierres y mantenimientos | 06 §3 |
| `notification` | Destinatarios, canales, avisos, boletín, encuestas y presupuesto diario; correo por puerto con un adaptador por proveedor | 06 §3, D-17 |
| `reporting` | Indicadores, reportes y exportación | 06 §3 |
| `scheduling` | Tareas programadas con bloqueo por fila | 06 §3, D-16 |
| `assistant` | Asistente con herramientas que son los servicios de aplicación, sin acceso propio a datos; modelo por puerto | 06 §3, D-10 |
| `operations` | Tareas de operadores e incidencias | 06 §3, D-24 |
| `integration` | API pública y *webhooks*; claves, alcances y cuotas | 06 §3, D-23 |
| `identity` | Usuarios, roles y alcance por espacio | 06 §3, D-09, D-11 |
| `audit` | Auditoría y registros de aplicación | 06 §3, D-18 |
| `shared` | Pendiente de F0: el diseño nombra el módulo pero no fija su contenido | 06 §3 |

## Reglas de comunicación

- Los módulos se comunican por llamadas a interfaces públicas o por eventos internos registrados; si un consumidor falla, el evento se reintenta. Ningún módulo lee las tablas de otro.
- El asistente no tiene acceso propio a datos: sus herramientas son los servicios de aplicación que usa la interfaz, con la misma autorización.
- Correo y modelo de lenguaje entran por puertos con un adaptador por proveedor, de modo que su caída degrada la función y no la plataforma (INV-09, INV-10).
- La ingesta depende solo de la cola y escribe lecturas y agregados; el resto reacciona a sus eventos (INV-01).

## Decisiones de esta vista

- El diagrama de 03 §6 dibuja 14 módulos; 06 §3 enumera 16. Se añaden `integration` y `shared` desde 06 §3. Las dependencias de `integration` (más allá de recibir la API pública, D-23) y el contenido de `shared` están pendientes de F0 y no se dibujan.
- El módulo `devices` figura con la lista de 03 y de 06 §3 combinadas (eventos y despliegues vienen de 06 §3; vistas, de 03 §6).
- La relación de todos los módulos con `audit` se expresa en la etiqueta del módulo y no con una flecha desde el contenedor del núcleo, para no dibujar una arista del contenedor del núcleo hacia uno de sus propios módulos.

## Convenciones

Colores y sintaxis como en `c4-context.md`.
