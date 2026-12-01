// Textos de la duración de las entregas y de la dirección SensorThings por nodos (CAMBIO-019).
import { registerMessages, t, type Key } from "../../i18n";

const messages = {
  "apiadm.dl.col.duration": "Duración",
  "apiadm.dl.ms": "{ms} ms",
  "sensorthings.previous": "La dirección anterior, con un elemento por espacio, sigue disponible: {url}",
};

registerMessages(messages);

export const tx = (key: keyof typeof messages, params?: Record<string, string | number>) => t(key as Key, params);
