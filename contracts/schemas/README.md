# Contratos · JSON Schema

Esquemas JSON de los mensajes de los nodos, de la configuración que reciben y de las órdenes que se les envían.
Un mensaje que no valida contra su esquema se rechaza en la ingesta.

**Estado.** v1 (SPEC-002): sobre, `readings`, `occupancy`, `heartbeat`, `event`, `ack`, `presence` (LOTE-F1-04, aditivo), `command`, catálogo de órdenes, `job-document`, `node-config` v2 y documentos del *Shadow*. F4 (ADR-0024): `zone-set` (Shadow `zones`, peor caso ≤ 7 680 B), `zones-shadow`, `validation` (partes por la ingesta) y `confidence` opcional en `occupancy`. F5 (SPEC-027, SPEC-030; ADR-0025, ADR-0028): `cert-rotation-job`, `cert-csr` y `cert-issued` (rotación con CSR en el nodo; nunca clave privada), `diagnostic-result` (≤ 8 KiB, en `ack.result`), orden `set_mode`, clase `diagnostic` cerrada (siete tipos, solo `admin`, con sesión), eventos `certificate_rotated` y `mode_changed`, y `mode`/`mode_profile` en `node-config` v2 (aditivo). JSON Schema 2020-12.
