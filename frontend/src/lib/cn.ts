// Une clases condicionales. No resuelve conflictos entre utilidades (sin tailwind-merge, ~12 kB gzip del presupuesto de RNF-17).
import { clsx, type ClassValue } from "clsx";

export const cn = (...entradas: ClassValue[]) => clsx(entradas);
