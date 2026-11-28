// Catálogo único de textos visibles en español: claves en inglés, valores en español, listo para traducir.
// Ningún componente lleva texto propio; `tools/policy/ui-paths.txt` aplica aquí los términos vetados de `ui-terms.txt`.
// Cada funcionalidad aporta su parte en `es/<f>.ts` y este índice las combina (las claves no se repiten).
import { common } from "./es/common";
import { login } from "./es/login";
import { panel } from "./es/panel";
import { variables } from "./es/variables";

export const es = { ...common, ...panel, ...variables, ...login } as const;

export type MessageKey = keyof typeof es;
