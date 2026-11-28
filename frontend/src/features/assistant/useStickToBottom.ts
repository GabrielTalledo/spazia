// Sigue el final de la conversación solo si la persona ya estaba abajo; si subió a leer, ofrece volver (FE-74).
// Importado del MVP (asistente/scroll, DLT-029).
import { useCallback, useEffect, useRef, useState } from "react";

export interface Metrics {
  scrollTop: number;
  scrollHeight: number;
  clientHeight: number;
}

export const nearBottom = (m: Metrics, margin = 120) => m.scrollHeight - m.scrollTop - m.clientHeight <= margin;

export function useStickToBottom(version: unknown) {
  const ref = useRef<HTMLDivElement>(null);
  const [away, setAway] = useState(false);

  const toBottom = useCallback(() => {
    const node = ref.current;
    if (!node) return;
    node.scrollTop = node.scrollHeight;
    setAway(false);
  }, []);

  const onScroll = useCallback(() => {
    if (ref.current) setAway(!nearBottom(ref.current));
  }, []);

  useEffect(() => {
    if (!away) toBottom();
  }, [version, away, toBottom]);

  return { ref, away, toBottom, onScroll };
}
