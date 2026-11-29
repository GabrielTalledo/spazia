// Respuesta de la CDN con el núcleo apagado (ADR-0010): 503 sin pasar por ningún origen.
function handler(event) {
  var uri = event.request.uri;
  var isApi = uri.indexOf('/api/') === 0 || uri.indexOf('/sensorthings/') === 0;
  var headers = {
    'cache-control': { value: 'no-store' },
    'retry-after': { value: '3600' },
    'content-type': { value: isApi ? 'application/problem+json' : 'text/html; charset=utf-8' }
  };
  var body = isApi
    ? JSON.stringify({
        type: 'about:blank',
        title: 'Servicio fuera de ventana',
        status: 503,
        detail: 'Spazia no está disponible en este momento. Vuelve a intentarlo más tarde.'
      })
    : '<!doctype html><html lang="es"><head><meta charset="utf-8"><title>Spazia · Fuera de servicio</title>' +
      '<meta name="viewport" content="width=device-width,initial-scale=1"></head><body>' +
      '<main style="font-family:system-ui,sans-serif;max-width:32rem;margin:20vh auto;padding:0 1rem">' +
      '<h1>Spazia no está disponible ahora</h1><p>El servicio está fuera de su horario de operación. ' +
      'Vuelve a intentarlo más tarde.</p></main></body></html>';
  return { statusCode: 503, statusDescription: 'Service Unavailable', headers: headers, body: body };
}
