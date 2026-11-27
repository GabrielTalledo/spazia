// Respaldo de la web de página única (ADR-0010): solo en el comportamiento por defecto, que sirve
// el depósito de la web. Las rutas del cliente (sin extensión) se reescriben a /index.html; las
// rutas /api/* y /auth/* tienen su propio comportamiento y conservan los errores del núcleo.
function handler(event) {
  var request = event.request;
  var uri = request.uri;
  var last = uri.substring(uri.lastIndexOf('/') + 1);
  if (last.indexOf('.') === -1) {
    request.uri = '/index.html';
  }
  return request;
}
