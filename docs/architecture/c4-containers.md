# C4 · Nivel 2: contenedores

Muestra las piezas ejecutables y los almacenes que componen la plataforma, dónde corre cada una y cómo se comunican. Es la vista de contexto con un nivel más de detalle; los módulos del núcleo están en `c4-components.md`.

**Fuentes de diseño.** Documento 03 §6 «Vista de despliegue» y D-02 (núcleo sin estado), D-03 (EC2 ARM en grupo de autoescalado de 1), D-04 (PostgreSQL en RDS, una zona), D-05 (ingesta por cola), D-06 y D-07 (agente, *Shadow*, órdenes, *Jobs*), D-08 (SSE y CDN), D-13 (CloudFront como única entrada), D-20 (OpenTofu, cloud-init, Docker), D-22 (imágenes del espacio), D-27 (vistas de la cámara sin almacenamiento), D-28 (nodo dividido), INV-13 (la instancia no guarda estado), SD-05 (emulador), SD-13 (entorno único y autorreparación), DLT-003 (plan de la CDN, propuesto) y DLT-008 (volcado lógico en depósito propio). La estructura de carpetas sigue 06 §3.

```mermaid
flowchart LR
  classDef persona fill:#fff3bf,stroke:#b08900,color:#000
  classDef navegador fill:#d0ebff,stroke:#1c7ed6,color:#000
  classDef plataforma fill:#d3f9d8,stroke:#2b8a3e,color:#000
  classDef nube fill:#ffe8cc,stroke:#d9480f,color:#000
  classDef borde fill:#e5dbff,stroke:#6741d9,color:#000
  classDef externo fill:#e9ecef,stroke:#495057,color:#000

  subgraph USR["Personas"]
    PU["Roles user, operator, admin"]:::persona
  end
  subgraph NAV["Navegador"]
    WB["Aplicación web<br/>SPA React, cookie de sesión"]:::navegador
  end
  subgraph EDGE["Borde y emulación"]
    AGT["Agente del nodo<br/>Python bajo systemd, cola SQLite WAL de 7 días"]:::borde
    CNT["Proceso de conteo<br/>captura en memoria"]:::borde
    HMI["Pantalla y zumbador"]:::borde
    SEN["Cabezal exterior<br/>UV, temperatura y humedad"]:::borde
    EMU["Emulador de nodos<br/>interfaz web, mismo agente con controladores simulados"]:::borde
  end
  subgraph CLOUD["Nube: AWS us-east-1"]
    CF["CloudFront<br/>única entrada"]:::nube
    S3W[("S3<br/>web estática")]:::nube
    IOT["IoT Core<br/>broker, Shadow, Jobs, regla"]:::nube
    Q["SQS de ingesta<br/>y cola de fallidos"]:::nube
    DB[("RDS PostgreSQL<br/>una zona, recuperación a un punto en el tiempo")]:::nube
    S3A[("S3<br/>artefactos, fotos y volcados")]:::nube
    OBS["CloudWatch, presupuestos<br/>y sonda externa en una función"]:::nube
    PS["Almacén de parámetros<br/>secretos cifrados"]:::nube
  end
  subgraph PLAT["Plataforma: EC2 ARM en grupo de autoescalado de 1"]
    CORE["Contenedor del núcleo<br/>proxy TLS, API REST, SSE, planificador"]:::plataforma
    MQC["Cliente MQTT efímero<br/>vistas de la cámara"]:::plataforma
  end
  subgraph PROV["Proveedores y sistemas externos"]
    G["Google OIDC"]:::externo
    LLM["Modelo de lenguaje"]:::externo
    MAIL["Correo"]:::externo
    EXT["Clientes de la API pública"]:::externo
  end

  PU --> WB
  WB -->|"HTTPS"| CF
  CF --> S3W
  CF -->|"HTTPS + cabecera secreta"| CORE
  SEN -->|"cable I2C apantallado"| AGT
  CNT -->|"conteo, solo números"| AGT
  AGT --> HMI
  AGT -->|"MQTT 8883, TLS mutuo"| IOT
  EMU -->|"MQTT, mismo contrato que el nodo"| IOT
  IOT -->|"Basic Ingest"| Q
  Q -->|"sondeo largo"| CORE
  CORE -->|"TLS 5432"| DB
  CORE -->|"Shadow, órdenes y Jobs por HTTPS"| IOT
  MQC -->|"tópico aleatorio por solicitud"| IOT
  CORE --- MQC
  CORE --> S3A
  CORE --> PS
  OBS -->|"sonda cada minuto"| CF
  CORE --> G
  CORE --> LLM
  CORE --> MAIL
  EXT -->|"API pública + webhooks firmados"| CF
```

## Lectura

- **Una sola entrada.** CloudFront sirve la web estática desde S3 y reenvía la API y el flujo en vivo al núcleo con una cabecera secreta; el origen solo admite la lista de prefijos de CloudFront (D-13). El plan de la CDN depende de la elegibilidad de la cuenta: la infraestructura como código lo parametriza (DLT-003, propuesto).
- **Núcleo sin estado.** El contenedor del núcleo corre en una instancia EC2 ARM dentro de un grupo de autoescalado de 1, sin balanceador (D-02, D-03). Base, cola, depósitos y parámetros viven fuera de la instancia (INV-13), de modo que reemplazarla no pierde datos.
- **Ingesta desacoplada.** El nodo publica por MQTT con TLS mutuo; una regla de IoT Core entrega a una cola con cola de fallidos y el núcleo la consume por sondeo largo (D-05). Si el núcleo cae o se despliega, los mensajes esperan en la cola (INV-01).
- **Tres vías hacia el nodo.** Configuración por *Shadow*, acciones efímeras por tópico con vigencia y archivos por *Jobs*, todas desde el núcleo por HTTPS hacia IoT Core (D-07).
- **Vistas de la cámara.** El cliente MQTT efímero es la única conexión del núcleo al *broker* que no es HTTPS. Existe para que ninguna imagen pase por un servicio que la guarde; ningún depósito recibe imágenes de la cámara (D-27).
- **Nodo dividido.** La unidad interior concentra cómputo, certificado, cámara y señalización local; el cabezal exterior solo lleva sensores, sin credenciales ni almacenamiento (D-28).
- **Emulador.** Reutiliza el mismo agente con controladores simulados y publica con el mismo contrato que el nodo real (SD-05, D-06). Los generadores de carga de flotas grandes (DLT-012, propuesto) son herramientas de prueba y no forman parte de la plataforma en ejecución.
- **Observabilidad fuera de la instancia.** La sonda externa y las alarmas corren fuera del núcleo; el silencio de la sonda también alarma (D-19, SD-13).
- **Pendiente de F0.** El nombre exacto de los recursos de nube, el contenido de los artefactos desplegados y el lugar donde se ejecuta el emulador se fijan en la infraestructura como código, en los contratos (`contracts/`) y en la especificación del nodo.

## Convenciones

Los colores son los de `c4-context.md`. Los cilindros son almacenes de datos. Sintaxis `flowchart` de Mermaid.
