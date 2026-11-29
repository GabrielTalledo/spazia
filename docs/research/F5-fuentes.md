# Fuentes externas de F5

Verificación de los supuestos externos de las SPEC-025 a 030 y de la IaC de F5 (LOTE-F5-01, tarea 9). Consulta: 2026-11-29. Veredictos: CONFIRMADO, DISTINTO, NO ENCONTRADO; lo no confirmado queda [NO VERIFICADO].

| # | Supuesto | Veredicto | Fuente y cita breve | Implicación |
|---|---|---|---|---|
| 1a | `CreateCertificateFromCsr`: cuota | CONFIRMADO | https://docs.aws.amazon.com/general/latest/gr/iot-core.html (15 TPS por defecto, ajustable) | La rotación por lotes se acota a ≤ 15 solicitudes/s (SPEC-027). |
| 1b | Algoritmos de CSR | CONFIRMADO | https://docs.aws.amazon.com/iot/latest/apireference/API_CreateCertificateFromCsr.html: «RSA key with a length of at least 2048 bits» o NIST P-256; CSR ≤ 4096 caracteres | El nodo genera EC P-256 (ADR-0028). |
| 1c | Permiso IAM de emisión | CONFIRMADO | Misma página: acción `iot:CreateCertificateFromCsr` | Solo en el rol del aprovisionador (DPR-078). |
| 1d | `UpdateCertificate` | CONFIRMADO | https://docs.aws.amazon.com/iot/latest/apireference/API_UpdateCertificate.html: estados ACTIVE, INACTIVE, REVOKED; revocar desconecta los dispositivos | El núcleo desactiva el certificado anterior solo tras el acuse del nuevo. |
| 1e | `DetachThingPrincipal` y `DetachPolicy` | CONFIRMADO parcial | https://docs.aws.amazon.com/iot/latest/apireference/API_DetachThingPrincipal.html: «Detaches the specified principal from the specified thing»; asíncrona; acción `iot:DetachThingPrincipal` | La baja del certificado anterior espera la desvinculación; `DetachPolicy` queda [NO VERIFICADO]. |
| 2a | Jobs: tamaño del documento (32 KB) | CONFIRMADO | https://docs.aws.amazon.com/general/latest/gr/iot_device_management.html: documento de Job 32 768 B (ajustable); `DocumentSource` (URL) 1350 caracteres | Se mantiene el límite de 32 KB del arnés para `job-document` y `cert-rotation-job`. |
| 2b | Jobs concurrentes, `abortConfig` y `timeoutConfig` | CONFIRMADO parcial | Misma página: 500 Jobs concurrentes por cuenta y región (ajustable); configuraciones no listadas en cuotas | Sin riesgo de cuota para la flota piloto; `abortConfig`/`timeoutConfig` [NO VERIFICADO]. |
| 2c | Costo de Jobs | DISTINTO | https://aws.amazon.com/iot-device-management/pricing/: «Device Jobs» 0,003 USD por acción remota; 50 acciones/mes gratuitas | CALCULADO: 100 rotaciones o despliegues al mes ≈ 0,15 USD tras el nivel gratuito; dentro de RNF-11. |
| 3a | `getUpdates`: tiempo máximo de sondeo largo | DISTINTO | https://core.telegram.org/bots/api: sin tope documentado | Usar un sondeo de 30 s como supuesto propio (ADR-0027). |
| 3b | Sondeo frente a webhook | CONFIRMADO | Misma página: «This method will not work if an outgoing webhook is set up» | Sondeo exclusivo. |
| 3c | Límites de envío | CONFIRMADO | https://core.telegram.org/bots/faq: ~1 mensaje/s por chat, ~30/s global, 20/min en grupos; error 429 | Cola con esos límites y reintento ante 429 (SPEC-026). |
| 3d | `deleteWebhook` | CONFIRMADO | https://core.telegram.org/bots/api | Se invoca al arrancar el sondeo. |
| 4 | OGC SensorThings API 1.1 | CONFIRMADO parcial | https://docs.ogc.org/is/18-088/18-088.html: ocho entidades (Thing, Location, HistoricalLocation, Datastream, Sensor, ObservedProperty, Observation, FeatureOfInterest); clase de lectura con `$top`, `$skip`, `$filter`, `$expand` | La fachada de SPEC-030 cubre la lectura; el código para métodos no admitidos (405, decisión de ADR-0026) queda [NO VERIFICADO] en la norma. |
| 5 | Índice UV de SENAMHI con acceso programático | DISTINTO | Sin API pública; boletín PDF en https://www.senamhi.gob.pe y recursos en https://sinia.minam.gob.pe | Se confirma el respaldo rotulado de DPR-077 (sin API oficial). |
| 6a | Atribución CC BY 4.0 | CONFIRMADO | https://creativecommons.org/licenses/by/4.0/legalcode.es, §3(a)(1) | La API abierta declara autoría y transformaciones (ADR-0029). |
| 6b | Supresión con k = 5 | NO ENCONTRADO como norma | Convención académica (El Emam y Dankar, 2008); guía de control de divulgación: https://centre.humdata.org/learning-path/disclosure-risk-assessment-overview/statistical-disclosure-control-tutorial/ | k = 5 se justifica como convención; k = 10 queda como alternativa en ADR-0029. |
| 7 | Salida a Internet desde Lambda en VPC | CONFIRMADO (parcial) | https://docs.aws.amazon.com/lambda/latest/dg/configuration-vpc.html: la VPC necesita salida a Internet | El sondeo de Telegram exige salida; el mecanismo (NAT) queda [NO VERIFICADO]. |
