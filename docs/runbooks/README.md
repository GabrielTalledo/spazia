# Procedimientos operativos

Un archivo por procedimiento (despliegue, restauración, rotación de certificados, atención de alertas, etc.) con
pasos verificables, comprobación final y cómo deshacer.

| Procedimiento | Estado |
|---|---|
| [`main-protection.md`](main-protection.md): protección de `main` (SD-17) | escrito; se aplica tras el primer PR en verde |
| [`ingest-dlq-redrive.md`](ingest-dlq-redrive.md): reingreso desde la cola de fallidos de la ingesta (03 D-05, alarma con 1 mensaje, PV-05) | escrito (LOTE-F1-04) |
| [`remote-state.md`](remote-state.md): operación del estado remoto de la IaC, `plan` y `apply` en local y deriva diaria (SPEC-003 R30, R36) | escrito (LOTE-F0-07) |
| [`node-install.md`](node-install.md): instalación idempotente del agente en el nodo, unidad systemd, cortafuegos, NTP y certificado (D-06, AA-10) | escrito (LOTE-F1-07); ensayado en contenedor |
| [`node-network.md`](node-network.md): Wi-Fi de respaldo y MQTT por 443 con ALPN (D-28, RS-03, RG-01, RG-11) | escrito (LOTE-F1-07); PV-01 pendiente |
| [`node-provisioning.md`](node-provisioning.md): alta idempotente de nodos con `scripts/provision-node` (R36, RNF-12, INV-06) | escrito (LOTE-F1-08); nube [NO VERIFICADO] |
| [`identity-secrets.md`](identity-secrets.md): carga sin eco del secreto OAuth y de las claves de identidad (SPEC-003 R6, D-09) | escrito (LOTE-F2-03); nube [NO VERIFICADO] |
| [`node-quarantine.md`](node-quarantine.md): reactivación de un nodo cortado, con TOTP y auditoría (R42, INV-15) | escrito (LOTE-F1-06); nube [NO VERIFICADO] |
| [`alarms.md`](alarms.md): atención de cada alarma y el requisito que la origina (DLT-020) | escrito (LOTE-F6-01) |
