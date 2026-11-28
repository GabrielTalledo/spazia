// Textos de la vista de detección: registra su catálogo al cargarse y ofrece `tx`, con clave tipada contra ese catálogo.
import { registerMessages, t, type Key, type Params } from "../../i18n";
import { detectionMessages } from "../../i18n/es/detection";

registerMessages(detectionMessages);

export type DKey = keyof typeof detectionMessages;

/** Texto del catálogo de detección (o del común) con sus parámetros. */
export const tx = (key: DKey | Key, params?: Params): string => t(key as Key, params);
