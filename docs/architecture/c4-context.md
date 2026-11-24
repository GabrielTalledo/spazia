# C4 · Nivel 1: contexto del sistema

Muestra quién usa la plataforma, con qué sistemas externos se relaciona y por dónde entra y sale la información. El detalle interno está en `c4-containers.md` y `c4-components.md`.

**Fuentes de diseño.** Documento 03 §6 «Vista de contexto»; D-01 (plataforma propia sobre IoT Core), D-09 (ingreso con Google), D-10 (modelo de lenguaje tras un puerto), D-17 (correo tras un puerto), D-23 (API pública), D-28 (nodo dividido); SD-10 (roles: Usuario, Operador, Administrador); INV-09 e INV-10 (la caída de un proveedor degrada la función, no la plataforma).

```mermaid
flowchart LR
  classDef persona fill:#fff3bf,stroke:#b08900,color:#000
  classDef navegador fill:#d0ebff,stroke:#1c7ed6,color:#000
  classDef plataforma fill:#d3f9d8,stroke:#2b8a3e,color:#000
  classDef nube fill:#ffe8cc,stroke:#d9480f,color:#000
  classDef borde fill:#e5dbff,stroke:#6741d9,color:#000
  classDef externo fill:#e9ecef,stroke:#495057,color:#000

  U["Usuario<br/>(rol user)"]:::persona
  O["Operador<br/>(rol operator)"]:::persona
  A["Administrador<br/>(rol admin)"]:::persona
  B["Navegador web<br/>(móvil o escritorio)"]:::navegador
  P["Spazia<br/>núcleo modular + web"]:::plataforma
  IOT["AWS IoT Core<br/>(identidad y mensajería de dispositivos)"]:::nube
  N["Nodo de borde dividido<br/>(unidad interior y cabezal exterior)"]:::borde
  IDP["Google OIDC<br/>(dominios permitidos)"]:::externo
  LLM["Proveedor del modelo de lenguaje"]:::externo
  MAIL["Proveedor de correo<br/>(adaptador configurable)"]:::externo
  EXT["Sistemas externos<br/>(campus virtual, aplicación móvil)"]:::externo

  U --> B
  O --> B
  A --> B
  B <-->|"HTTPS + actualización en vivo"| P
  B -->|"ingreso federado"| IDP
  N <-->|"MQTT sobre TLS mutuo"| IOT
  IOT -->|"regla de ingesta y cola"| P
  P -->|"configuración, órdenes, trabajos"| IOT
  P -->|"herramientas y respuesta, sin datos personales"| LLM
  P -->|"alertas, avisos, reportes"| MAIL
  EXT <-->|"API pública + webhooks firmados"| P
```

## Lectura

- Las personas solo interactúan por el navegador, con un rol: `user`, `operator` o `admin` (SD-10). El ingreso se federa con un único proveedor de identidad (D-09).
- El nodo nunca habla directamente con la plataforma: toda su comunicación pasa por IoT Core, que autentica cada dispositivo con su certificado y aplica su política (D-01, D-05).
- Los sistemas externos usan la API pública con claves de cliente, alcances y cuotas (D-23) y reciben *webhooks* firmados.
- Los tres proveedores externos que reciben datos (identidad, modelo de lenguaje y correo) reciben lo mínimo necesario. El de correo es un adaptador: arranca con un proveedor de partida y pasa a Amazon SES cuando la cuenta sale del *sandbox* (D-17), por eso figura como externo y no como servicio de la nube.

## Convenciones

Colores: amarillo, personas; azul, navegador; verde, plataforma de código propio; naranja, servicios de nube administrados; violeta, borde (nodo); gris, proveedores y sistemas externos. Sintaxis `flowchart` de Mermaid.
