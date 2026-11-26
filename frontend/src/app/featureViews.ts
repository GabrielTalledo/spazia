// Andamiaje de F2: cada *feature* declara sus vistas por ruta de la lista única como cargadores diferidos,
// para que ninguna sume al paquete inicial (SPEC-004 §2.12, DLT-040).
import type { ComponentType } from "react";

export type ViewLoader = () => Promise<{ default: ComponentType }>;
export type FeatureViews = Readonly<Partial<Record<string, ViewLoader>>>;
