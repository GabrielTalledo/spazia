// Tipos de la API tomados del contrato generado (X-26); la web no declara formas propias de lo que viene del núcleo.
import type { components } from "./schema";

export type Me = components["schemas"]["Me"];
export type Role = Me["role"];
