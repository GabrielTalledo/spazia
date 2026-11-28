# Contratos · JSON Schema

Esquemas JSON de los mensajes de los nodos, de la configuración que reciben y de las órdenes que se les envían.
Un mensaje que no valida contra su esquema se rechaza en la ingesta.

**Estado.** v1 (SPEC-002): sobre, `readings`, `occupancy`, `heartbeat`, `event`, `ack`, `presence` (LOTE-F1-04, aditivo), `command`, catálogo de órdenes, `job-document`, `node-config` v2 y documentos del *Shadow*. F4 (ADR-0024): `zone-set` (Shadow `zones`, peor caso ≤ 7 680 B), `zones-shadow`, `validation` (partes por la ingesta) y `confidence` opcional en `occupancy`. JSON Schema 2020-12.
