# Contratos · AsyncAPI

Especificación AsyncAPI de los tópicos MQTT, sus cargas y las cadencias de publicación entre los nodos de
borde y la nube. Los nombres de tópicos y claves van en inglés.

**Estado.** `node-messaging.asyncapi.yaml` (AsyncAPI 3): canales de *Basic Ingest* (seis tipos desde 1.2.0, con `validation`), el canal de órdenes y los *Shadows* `config` y `zones` (SPEC-002, ADR-0024). `validationResult` queda obsoleto desde 1.2.0. 1.3.0 (SPEC-027, ADR-0028) añade `ingestCsr` (séptimo tipo de ingesta), `certIssued` y el Job `certRotationJob`.
