---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: seguridad, backend
informed: tesista
---

# ADR-0013 · Subida directa de fotos en dos pasos y procesamiento en el núcleo

Registra cómo se suben, validan, procesan y sirven las fotos de los espacios. Toca D-22 (fotos de espacios), D-16 y D-18 (menos componentes), INV-07 (ninguna imagen de cámara se guarda en la nube), INV-13 (la instancia no guarda estado) y el contrato 1.5.0 (`createPhotoUpload`, `confirmPhotoUpload`, `Photo.url_expires_at`, `uploadPhoto` obsoleta). No cambia el QUÉ: no hace falta delta.

## 1. Contexto

La subida multiparte por el núcleo (`uploadPhoto`, contrato 1.4.0) carga la memoria de la instancia pequeña y deja los metadatos EXIF (ubicación del autor). D-22 pide fotos con miniatura y tamaño medio, sin datos personales, servidas desde la CDN.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | No cambiar nada: multiparte al núcleo | Ya existe | Memoria del núcleo; EXIF sin limpiar |
| B | Subida directa al almacén con URL prefirmada y confirmación; procesamiento asíncrono en el módulo `space` | Núcleo libre de bytes en la subida; sin componente nuevo | El núcleo decodifica la imagen al procesar |
| C | Igual que B, pero procesar con una función nueva disparada por el almacén | Aísla la decodificación | Un componente más, contra D-16/D-18; más IaC y permisos |

## 3. Decisión

Se elige **B**.

1. `POST /spaces/{id}/photo-uploads` valida tipo declarado (JPEG o PNG) y tamaño (≤ 10 MiB) y devuelve una URL PUT prefirmada de vida corta (≈ 5 min, ESTIMADO) con el tipo firmado, hacia el prefijo `incoming/` del almacén privado de fotos, que expira por regla de ciclo de vida.
2. `POST /spaces/{id}/photos/{photo_id}/confirm` comprueba el tamaño real del objeto y sus bytes iniciales (firma del formato) y responde 202.
3. El módulo `space` decodifica con tope de píxeles (contra bombas de descompresión), aplica la orientación EXIF, recodifica en JPEG miniatura (≈ 320 px) y medio (≈ 1280 px), lo que elimina todo EXIF, y borra el original.
4. Se sirve por la CDN con URL firmadas (política fija, grupo de claves). La clave privada se genera fuera de la IaC y vive en un parámetro cifrado; en la IaC solo va la clave pública, así el estado no guarda secretos. `Photo.url_expires_at` indica cuándo renovar.

Este flujo solo recibe fotos subidas por personas; ninguna imagen de cámara entra en él (INV-07). El trabajo pendiente se reconstruye desde la base (fotos confirmadas aún `pending`), de modo que destruir la instancia a mitad del procesamiento no pierde fotos (INV-13). La biblioteca de redimensionado y su versión están [NO VERIFICADO] y las fija el lote del módulo `space`.

## 4. Consecuencias

- **Buenas.** Sin EXIF ni original guardado; el núcleo no recibe bytes en la subida; sin componente nuevo.
- **Malas.** La decodificación consume CPU del núcleo (acotada por el tope de píxeles y una cola de un solo trabajador); los clientes deben renovar URL vencidas.
- **Obligaciones.** Migración `V202611261010__space_map_layers_and_uploads.sql` (estado `pending`, `upload_expires_at`, comprobaciones de tamaño y de foto lista); contrato 1.5.0; IaC (prefijo con expiración, grupo de claves de la CDN, parámetro cifrado); `docs/architecture/` (vista de despliegue y de datos).

## 5. Mejor argumento en contra

«Decodificar imágenes subidas en el mismo proceso que atiende la API es un riesgo de disponibilidad». Respuesta: el tope de píxeles y de tamaño, la cola de un trabajador y la confirmación previa por firma del formato acotan el costo; si la medición muestra latencias afectadas, la opción C queda como salida.

## 6. Condición de cambio

Reabrir si el procesamiento eleva la latencia p95 de la API por encima de RNF-09 (p95 ≤ 300 ms en lecturas) durante una subida (MEDIDO), o si el volumen de fotos supera lo previsto en D-22.

## 7. Verificación

- Prueba de módulo `space`: un JPEG con EXIF de ubicación sale sin EXIF; una imagen por encima del tope de píxeles se rechaza (422); un objeto con firma que no coincide con el tipo declarado se rechaza.
- Prueba de la migración: una foto `ready` sin miniatura falla por `ck_space_photo_ready`; una `pending` sin `upload_expires_at` falla por `ck_space_photo_pending`.
- Prueba de contrato de `createPhotoUpload` (201) y `confirmPhotoUpload` (202, 409, 422).
- [NO VERIFICADO] comportamiento de caché de la CDN con URL firmadas hasta el lote de infraestructura.
