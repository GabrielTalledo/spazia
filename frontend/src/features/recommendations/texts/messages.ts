// Textos del editor de consejos: se registran al cargar la sección (catálogo único de i18n/index.ts).
export const recommendationTextsMessages = {
  "recsTexts.title": "Textos de los consejos",
  "recsTexts.hint":
    "Cambia cómo se redacta cada consejo de este espacio. Se aplica al momento, sin esperar una nueva versión de Spazia.",
  "recsTexts.vars": "Puedes usar {vars}; se reemplazan por el valor medido en ese momento.",
  "recsTexts.var.iuv": "índice UV",
  "recsTexts.var.temperatura": "temperatura en °C",
  "recsTexts.preview": "Así se verá:",
  "recsTexts.updated": "Última edición {date}",
  "recsTexts.count": "{n} de {max}",
  "recsTexts.save": "Guardar cambios",
  "recsTexts.discard": "Descartar",
  "recsTexts.saved": "Textos guardados; los consejos ya usan la nueva redacción.",
  "recsTexts.pending": "{n} con cambios sin guardar",
  "recsTexts.err.empty": "Escribe el texto del consejo.",
  "recsTexts.err.long": "Máximo {max} caracteres.",
  "recsTexts.err.var": "No reconocemos {var}. Usa solo las variables indicadas.",
  "recsTexts.err.save": "No se pudieron guardar los textos. Revisa los marcados e inténtalo de nuevo.",
  "recsTexts.error": "No pudimos cargar los textos de los consejos.",
  "recsTexts.empty.title": "Este espacio aún no tiene consejos editables",
  "recsTexts.empty.hint": "Aparecerán cuando el espacio mida radiación UV o temperatura.",
} satisfies Record<string, string>;
