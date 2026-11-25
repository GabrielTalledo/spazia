// Analizador de ESLint para TypeScript y JSX sobre oxc-parser.
// Motivo: typescript-eslint exige la API de TypeScript 5 o 6 y TypeScript 7 no la expone; la regla de literales no necesita tipos.
import { parseSync } from "oxc-parser";

function indiceDeLineas(texto) {
  const inicios = [0];
  for (let i = 0; i < texto.length; i++) if (texto[i] === "\n") inicios.push(i + 1);
  return inicios;
}

function posicion(inicios, desplazamiento) {
  let bajo = 0;
  let alto = inicios.length - 1;
  while (bajo < alto) {
    const medio = (bajo + alto + 1) >> 1;
    if (inicios[medio] <= desplazamiento) bajo = medio;
    else alto = medio - 1;
  }
  return { line: bajo + 1, column: desplazamiento - inicios[bajo] };
}

function conUbicacion(nodo, inicios) {
  if (Array.isArray(nodo)) {
    nodo.forEach((hijo) => conUbicacion(hijo, inicios));
    return;
  }
  if (nodo === null || typeof nodo !== "object") return;
  if (typeof nodo.start === "number" && typeof nodo.end === "number") {
    nodo.range = [nodo.start, nodo.end];
    nodo.loc = { start: posicion(inicios, nodo.start), end: posicion(inicios, nodo.end) };
  }
  for (const clave of Object.keys(nodo)) {
    if (clave !== "loc" && clave !== "range") conUbicacion(nodo[clave], inicios);
  }
}

export function parseForESLint(codigo, opciones) {
  const archivo = opciones.filePath ?? "archivo.tsx";
  const lang = archivo.endsWith(".tsx") ? "tsx" : archivo.endsWith(".ts") ? "ts" : "jsx";
  const resultado = parseSync(archivo, codigo, { lang, astType: lang === "jsx" ? "js" : "ts", range: true });
  if (resultado.errors.length > 0) {
    const error = new SyntaxError(resultado.errors[0].message);
    throw Object.assign(error, { lineNumber: 1, column: 1 });
  }
  const inicios = indiceDeLineas(codigo);
  const ast = resultado.program;
  conUbicacion(ast, inicios);
  ast.comments = resultado.comments.map((comentario) => {
    const nodo = { ...comentario, range: [comentario.start, comentario.end] };
    nodo.loc = { start: posicion(inicios, comentario.start), end: posicion(inicios, comentario.end) };
    return nodo;
  });
  ast.tokens = [];
  ast.range = [0, codigo.length];
  ast.loc = { start: { line: 1, column: 0 }, end: posicion(inicios, codigo.length) };
  return { ast };
}

export default { parseForESLint };
