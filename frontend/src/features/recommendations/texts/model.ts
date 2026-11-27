// Lógica pura del editor de consejos (FE-109): variables admitidas, validación y vista previa por segmentos.
// Las variables son las que sustituye el núcleo al emitir el consejo (recommendation/internal): {iuv} y {temperatura}.
export const VARIABLES = ["iuv", "temperatura"] as const;
export type Variable = (typeof VARIABLES)[number];
export const MAX_LENGTH = 280;

export type TextError = {
  key: "recsTexts.err.empty" | "recsTexts.err.long" | "recsTexts.err.var";
  params?: Record<string, string | number>;
};

const MARCA = /\{([^{}]*)\}/g;

/** Primer problema del texto o `null`; el servidor vuelve a validar. */
export function validateText(texto: string): TextError | null {
  const limpio = texto.trim();
  if (!limpio) return { key: "recsTexts.err.empty" };
  if (texto.length > MAX_LENGTH) return { key: "recsTexts.err.long", params: { max: MAX_LENGTH } };
  for (const m of texto.matchAll(MARCA)) {
    if (!(VARIABLES as readonly string[]).includes(m[1])) return { key: "recsTexts.err.var", params: { var: m[0] } };
  }
  return null;
}

export type Segment = { text: string; variable?: Variable };

/** Parte el texto en literales y variables para resaltarlas en la vista previa. */
export function segments(texto: string): Segment[] {
  const out: Segment[] = [];
  let i = 0;
  for (const m of texto.matchAll(MARCA)) {
    const ini = m.index ?? 0;
    if (ini > i) out.push({ text: texto.slice(i, ini) });
    const v = m[1] as Variable;
    out.push((VARIABLES as readonly string[]).includes(v) ? { text: m[0], variable: v } : { text: m[0] });
    i = ini + m[0].length;
  }
  if (i < texto.length) out.push({ text: texto.slice(i) });
  return out;
}

/** Solo los textos que cambiaron respecto de lo guardado. */
export function changed(guardados: Record<string, string>, borrador: Record<string, string>) {
  return Object.entries(borrador)
    .filter(([codigo, texto]) => guardados[codigo] !== texto)
    .map(([recommendation_code, text]) => ({ recommendation_code, text }));
}
