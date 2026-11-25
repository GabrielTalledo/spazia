// Gancho de lectura de las preferencias para los componentes que dependen de ellas.
import { useSyncExternalStore } from "react";
import { prefsStore } from "./store";

export function usePrefs() {
  return useSyncExternalStore(prefsStore.subscribe, prefsStore.getSnapshot);
}
