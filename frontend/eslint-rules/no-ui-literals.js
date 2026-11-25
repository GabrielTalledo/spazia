// Regla `no-ui-literals` (FE-96, DLT-019): ningún texto visible fuera del catálogo `src/i18n/`.
// Falla ante texto JSX no vacío y ante cadenas literales en aria-label, title, placeholder, alt y label.
const ATRIBUTOS = new Set([
  "aria-label",
  "aria-description",
  "aria-placeholder",
  "title",
  "placeholder",
  "alt",
  "label",
]);

const dentroDelCatalogo = (archivo) => /[\\/]src[\\/]i18n[\\/]/.test(archivo);

/** Una cadena literal, con o sin llaves, o una plantilla sin expresiones. */
function esCadenaLiteral(nodo) {
  if (!nodo) return false;
  if (nodo.type === "Literal") return typeof nodo.value === "string";
  if (nodo.type === "TemplateLiteral") return nodo.expressions.length === 0;
  return false;
}

/** @type {import("eslint").Rule.RuleModule} */
export const rule = {
  meta: {
    type: "problem",
    docs: { description: "Exige que todo texto visible salga del catálogo de textos (FE-96)." },
    schema: [],
    messages: {
      texto: "Texto visible fuera del catálogo: usa t('clave') de src/i18n.",
      atributo: "El atributo «{{nombre}}» lleva un texto literal: usa t('clave') de src/i18n.",
    },
  },
  create(contexto) {
    if (dentroDelCatalogo(contexto.filename ?? contexto.getFilename())) return {};
    return {
      JSXText(nodo) {
        if (nodo.value.trim() !== "") contexto.report({ node: nodo, messageId: "texto" });
      },
      JSXExpressionContainer(nodo) {
        const padre = nodo.parent;
        if (padre?.type === "JSXAttribute") return;
        if (
          esCadenaLiteral(nodo.expression) &&
          String(nodo.expression.value ?? nodo.expression.quasis?.[0]?.value?.cooked).trim() !== ""
        ) {
          contexto.report({ node: nodo, messageId: "texto" });
        }
      },
      JSXAttribute(nodo) {
        const nombre = nodo.name.type === "JSXIdentifier" ? nodo.name.name : null;
        if (!nombre || !ATRIBUTOS.has(nombre) || !nodo.value) return;
        const valor = nodo.value.type === "JSXExpressionContainer" ? nodo.value.expression : nodo.value;
        if (esCadenaLiteral(valor)) contexto.report({ node: nodo, messageId: "atributo", data: { nombre } });
      },
    };
  },
};

export default rule;
