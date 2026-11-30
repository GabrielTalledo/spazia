// Ciclo del día (FE-206): solo CSS; el guion crea las capas y sigue la hora local. Fragmento propio, pedido al activarlo.
import "./daylight.css";
import type { Scene } from "./engine";

export type Phase = "dawn" | "day" | "dusk" | "night";

/** Tramo del día para una hora decimal (0 a 24). */
export function phaseOf(hour: number): Phase {
  if (hour >= 5 && hour < 8) return "dawn";
  if (hour >= 8 && hour < 17) return "day";
  if (hour >= 17 && hour < 19.5) return "dusk";
  return "night";
}

export function daylight(host: HTMLElement): Scene {
  host.appendChild(document.createElement("i"));
  const orbit = host.appendChild(document.createElement("b"));
  const place = () => {
    const now = new Date();
    const hour = now.getHours() + now.getMinutes() / 60;
    host.dataset.phase = phaseOf(hour);
    // El sol cruza el cielo de 6 a 18 h y la luna, el resto: suben hasta la mitad del recorrido y bajan.
    const path = ((hour + 6) % 12) / 12;
    orbit.style.transform = `translate(${(path - 0.5) * 76}%, ${(0.5 - Math.sin(Math.PI * path)) * 36}%)`;
  };
  place();
  const timer = window.setInterval(place, 60_000);
  return {
    dispose: () => {
      window.clearInterval(timer);
      delete host.dataset.phase;
    },
  };
}
