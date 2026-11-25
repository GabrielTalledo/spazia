# Conjunto persistent (06 §10, D-20). Sobrevive al apagado del entorno (D-14).
# Solo estructura en F0; los recursos se escriben en F1.
#
# Recursos previstos (nombres en local.names):
#   - IoT Core: tipo de Thing, política por dispositivo limitada a su propio
#     Thing, tópicos y Shadow (INV-06, RNF-12); regla de enrutamiento a la cola
#     de ingreso; política del cliente efímero del núcleo (D-27).
#   - Colas: ingreso y fallidos con retención local.queue_retention_seconds y
#     var.queue_max_receive_count (RNF-08 (b)).
#   - Depósitos: artefactos (URL prefirmadas, INV-12), respaldos (volcados
#     semanales, var.weekly_dumps_kept) y fotos; cifrados, sin acceso público,
#     con local.protected_tags.
#   - Registro de imágenes del núcleo con var.image_versions_kept.
#   - Parámetros bajo local.parameter_path (conexión a la base, imagen vigente y
#     anterior, cabecera secreta de origen con dos valores, administrador
#     semilla, proveedor del asistente). Solo se crean los nombres; los valores
#     secretos los carga el tesista fuera del repositorio.
#   - Zona del dominio var.domain_name, certificado de la CDN en us-east-1
#     (proveedor aws.us_east_1) y permiso de DNS acotado al registro del origen y
#     a _acme-challenge (SD-12).
#   - Sonda sintética (planificador de eventos + función) si var.probe_enabled,
#     con alarma por silencio de la sonda (DLT-020).
#
# Presupuestos de la cuenta al 50, 80 y 100 % con alerta por correo, sobre la
# meta de 70 USD/mes con impuestos y el límite de 100 (RNF-11): los crea el
# tesista en AA-01 (06 §10) y esta raíz los adopta con bloques import en
# LOTE-F0-07 (DLT-020), sin crear duplicados.
#   - La CDN y su regla de filtrado no se crean aquí: viven en environment y se
#     apagan con él (D-14); solo su certificado es persistente (DLT-003).
