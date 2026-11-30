// Halos de cielo (FE-206): solo CSS; el guion crea las tres capas. Fragmento propio, pedido al activarlo.
import type { Scene } from "./engine";
import "./halos.css";

export function halos(host: HTMLElement): Scene {
  for (let i = 0; i < 3; i += 1) host.appendChild(document.createElement("i"));
  return {};
}
