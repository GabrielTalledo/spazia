# Investigación acotada F4 · correos transaccionales y de alertas (CAMBIO-007)

Encargo: LOTE-F4-01. Fecha de consulta de todas las fuentes: 2026-11-27.
Límite aplicado: 5 fuentes oficiales consultadas (1 búsqueda y 4 lecturas). Lo no cubierto se marca [NO VERIFICADO].

## Fuentes

| # | Fuente oficial | URL | Cita breve (<15 palabras) | Uso |
|---|---|---|---|---|
| F1 | RFC 8058, IETF (One-Click) | https://www.rfc-editor.org/rfc/rfc8058 | «List-Unsubscribe=One-Click» es el valor exacto | Cabeceras de baja con POST |
| F2 | Google, requisitos de remitentes masivos (vigente 1 feb 2024) | https://support.google.com/a/answer/81126 | «Keep spam rates reported in Postmaster Tools below 0.30%.» | SPF/DKIM/DMARC, baja, quejas |
| F3 | Yahoo Sender Hub, estándares de envío (desde feb 2024) | https://senders.yahooinc.com/best-practices/ | «Honor unsubscribes within 2 days» | Baja y quejas (Yahoo) |
| F4 | Resend, docs de API y cabeceras (Context7, /websites/resend) | https://resend.com/docs/dashboard/emails/custom-headers | «Add custom headers to emails with Resend» | Cabeceras y límites |
| F5 | Microsoft Learn, resultados de búsqueda (no es doc normativa) | https://learn.microsoft.com/en-us/answers/questions/4575651/when-will-the-outlook-desktop-application-2016-and | «Outlook for Windows, specifically classic Outlook, renders HTML with Word's engine» | Compatibilidad Outlook (ver nota) |

Intentos sin éxito: la página de Microsoft sobre la API REST de Outlook no aplica; la página de `learn.microsoft.com` sobre CSS de Outlook devolvió 404 en una lectura directa. Fuentes de guías de correo transaccional (GitHub, Google Calendar, Stripe, PagerDuty) y de Litmus/Email on Acid no se consultaron por el límite de 6 fuentes: [NO VERIFICADO].

## Hallazgos

### RFC 8058 (F1)
- La cabecera `List-Unsubscribe` debe contener un URI HTTPS, y el remitente no debe devolver redirección HTTPS (sección 3.1).
- La baja es un POST HTTPS al URI, con `List-Unsubscribe=One-Click` en el cuerpo, preferentemente `multipart/form-data` (sección 3.2).
- La solicitud POST no lleva cookies ni autorización (sección 3.1).
- El consentimiento del usuario para la baja queda fuera de la especificación (sección 3.2). Para Spazia, esto implica que el usuario debe haber dado su consentimiento a recibir el tipo de correo que se da de baja.
- Inferencia propia: la RFC no obliga a procesar la baja sin confirmación; las guías de Google y Yahoo sí la piden para correo suscrito.

### Gmail (F2), vigente desde el 1 de febrero de 2024
- Remitentes de 5000 o más correos al día: SPF y DKIM, DMARC, y alineación del dominio `From:`.
- Correos de marketing y suscritos: cancelación con un clic y enlace visible en el cuerpo. Cabeceras: `List-Unsubscribe-Post: List-Unsubscribe=One-Click` y `List-Unsubscribe: <URL>`.
- Tasa de quejas de spam por debajo de 0,30 % en Postmaster Tools; la guía recomienda vigilar por debajo de 0,10 %.
- Inferencia propia: una alerta o confirmación de reserva es transaccional, no de marketing. Gmail no exige la cabecera a esos correos, pero los recordatorios y el resumen, que dependen de preferencias, sí deben llevarla.

### Yahoo (F3), desde febrero de 2024
- Todos los remitentes: SPF o DKIM como mínimo. Remitentes masivos: SPF y DKIM, y DMARC con al menos `p=none` que pase.
- Cancelación con un clic para marketing y suscritos; las bajas se procesan en un plazo de 2 días.
- Tasa de quejas por debajo de 0,3 %, calculada sobre correos entregados a bandeja de entrada.

### Resend (F4)
- Cabeceras personalizadas: objeto `headers` en el envío (ejemplo: `List-Unsubscribe`, `X-Entity-Ref-ID`).
- La documentación de Resend indica que para remitentes masivos RFC 8058 exige además `List-Unsubscribe-Post` y un endpoint POST.
- Límite por defecto: 10 solicitudes por segundo por equipo; exceso devuelve HTTP 429. Ventana por segundo, sin ráfaga.
- Límite diario de envío: [NO VERIFICADO] en esta consulta. El CAMBIO-007 lo fija en 100 al día; confirmar en la cuenta antes de pruebas masivas.

### Compatibilidad de clientes (F5, no normativa)
- Outlook clásico (Windows) usa el motor de Word: márgenes y relleno limitados, `background-image` poco fiable, `line-height` numérico no soportado, media queries no fiables.
- Outlook para iOS usa WebKit y suele respetar mejor CSS moderno.
- Gmail y Apple Mail: [NO VERIFICADO] en fuente oficial; la práctica habitual es usar estilos en línea y tablas.
- Modo oscuro: [NO VERIFICADO] en fuente oficial. Práctica común: fondos y colores explícitos en línea, sin depender de imágenes de fondo.
- Texto plano equivalente: [NO VERIFICADO] en fuente oficial en esta consulta; es práctica habitual de la RFC 2046 (multipart/alternative), no revisada aquí.

## Reglas de diseño accionables para la plantilla (F4)

1. Enviar siempre `multipart/alternative` con texto plano equivalente generado del mismo contenido. [NO VERIFICADO] como norma; práctica habitual.
2. Estilos en línea y tablas para el diseño; no usar media queries, `background-image` ni `line-height` numérico como única fuente de estilo.
3. Ancho máximo de 600 px en una columna única; imágenes con `width` y `height` explícitos y texto alternativo.
4. Jerarquía: título (tipo de aviso y severidad) → tabla de datos (espacio, fecha y hora en America/Lima, condición) → una sola acción principal (enlace).
5. Hora siempre en zona America/Lima con formato legible («sábado 5 de diciembre, 18:30»), nunca marca UTC ni identificadores.
6. Cabeceras para correos suscritos o de marketing: `List-Unsubscribe` con URL HTTPS y `List-Unsubscribe-Post: List-Unsubscribe=One-Click` (F1, F2).
7. Ruta de baja: POST sin cookies, sin redirección HTTPS, con ficha firmada y procesamiento inmediato (F1, F3: plazo de 2 días como tope).
8. Correos de alerta y confirmación de reserva: transaccionales; enlace visible a preferencias en el pie, sin exigir la baja con un clic (inferencia, a validar con el tesista).
9. Autenticación: SPF y DKIM alineados con el dominio `From:` y DMARC al menos `p=none` antes de envíos reales (F2, F3).
10. Presupuesto de envío: el límite de 10 solicitudes por segundo (F4) se respeta con cola; un 429 se reintenta con espera, no en ráfaga.
11. Vigilar la tasa de quejas por debajo de 0,1 % (objetivo) y bajo 0,3 % (límite de Gmail y Yahoo) en el panel de Postmaster Tools (F2, F3).
12. Escapar todo dato del usuario o de la reserva en HTML; el texto plano no lleva marcado.
13. Sin identificadores internos, siglas ni rótulos «simulado», «prueba» o «sintético» en el correo (constitución 10).
14. Contraste explícito de colores en modo claro y oscuro; probar en Outlook clásico antes de dar por cerrada la plantilla [NO VERIFICADO] en fuente oficial.
15. Limitar el correo a un tema visual por aviso; evitar imágenes obligatorias para entender el contenido.

## Pendientes para el tesista
- Confirmar el límite diario de Resend para la cuenta (100 al día en CAMBIO-007) y el procedimiento de Postmaster Tools.
- Decidir si las alertas y confirmaciones llevan cabecera `List-Unsubscribe` (inferencia del punto 8).
- Las guías de Litmus, Email on Acid, GitHub, Google Calendar, Stripe y PagerDuty quedan sin verificar: requieren una segunda ronda si el tesista la pide.
