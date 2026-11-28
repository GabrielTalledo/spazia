// Imagen efímera en memoria (INV-07, SPEC-024 R9): la URL `blob:` se revoca al vencer su vida, al reemplazarla, al cerrarla
// y al desmontar la vista. Nada pasa por el almacenamiento, la caché ni el historial del navegador.
import { useCallback, useEffect, useRef, useState } from "react";

export interface EphemeralImage {
  url: string;
  takenAt: Date;
}

/** `lifeS` null: dura hasta cerrarla o salir (imagen de configuración del editor). */
export function useEphemeralImage(lifeS: number | null) {
  const [image, setImage] = useState<EphemeralImage | null>(null);
  const [left, setLeft] = useState(0);
  const actual = useRef<string | null>(null);

  const discard = useCallback(() => {
    if (actual.current) URL.revokeObjectURL(actual.current);
    actual.current = null;
    setImage(null);
    setLeft(0);
  }, []);

  const show = useCallback(
    (blob: Blob) => {
      if (actual.current) URL.revokeObjectURL(actual.current);
      const url = URL.createObjectURL(blob);
      actual.current = url;
      setImage({ url, takenAt: new Date() });
      setLeft(lifeS ?? 0);
    },
    [lifeS],
  );

  useEffect(() => {
    if (!image || lifeS === null) return;
    const fin = image.takenAt.getTime() + lifeS * 1000;
    const tic = window.setInterval(() => {
      const quedan = Math.ceil((fin - Date.now()) / 1000);
      if (quedan <= 0) discard();
      else setLeft(quedan);
    }, 250);
    return () => window.clearInterval(tic);
  }, [image, lifeS, discard]);

  // Al desmontar se revoca lo que quede en memoria.
  useEffect(
    () => () => {
      if (actual.current) URL.revokeObjectURL(actual.current);
    },
    [],
  );

  return { image, left, show, discard };
}
