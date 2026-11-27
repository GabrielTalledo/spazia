# EV-033/034/035 · QA nube F2 parte 2 (2026-11-27, prod, sesiones SD-11)
Arneses: tools/measure/f2-cloud/ui_roles.mjs (EV-032), part3.py (EV-033), ui_f2b.mjs y ui_multi.mjs (EV-034), nodes_prov.py / nodes_run.py / nodes_measure.py (EV-035).
EV-033 part3.py 41/41 OK: CP-21 (user 403, gif y 50 MB rechazados, URL prefirmada, PUT, confirm 202, lista en <=20 s), FE-105 (thumb_url y medium_url firmadas por la CDN, descarga 200, sin chunk de metadatos, sin firma 403), FE-43 y FE-44 con operador asignado.
EV-034 navegador a 390 px: foto con thumb firmada carga (naturalWidth>0) para el operador; QR en /map y /admin/spaces (FE-41); selector con «Todos» y space=all en panel y mapa para user y admin (FE-98), 0 errores de consola.
EV-035 3 nodos emulados reales (IoT mTLS, reloj 1x): provision-node OK (registro, thing, certificado, asignación); datos llegan en lote cada ~5 min; ver crudo .json.
