// Contador que sube cuando llega un dato más reciente que el anterior (por el flujo o el sondeo); sirve de clave del destello.
// Importado del panel del prototipo; el destello solo se ve con el movimiento «expresivo» (token --flash).
import { useState } from "react";

interface Seen {
  ageS: number | null;
  fetchedAt: number;
}

/** Hay dato nuevo si su edad es menor que la que tendría el anterior al mismo instante. */
export function isNewDatum(prev: Seen | null, next: Seen, toleranceS = 2): boolean {
  if (!prev || prev.ageS === null || next.ageS === null) return false;
  const prevNow = prev.ageS + (next.fetchedAt - prev.fetchedAt) / 1000;
  return next.ageS < prevNow - toleranceS;
}

export function useNewDatumFlash(ageS: number | null, fetchedAt: number): number {
  const [state, setState] = useState<{ prev: Seen | null; key: number }>({ prev: null, key: 0 });
  const next: Seen = { ageS, fetchedAt };
  if (!state.prev || state.prev.ageS !== ageS || state.prev.fetchedAt !== fetchedAt) {
    setState({ prev: next, key: state.key + (isNewDatum(state.prev, next) ? 1 : 0) });
  }
  return state.key;
}
