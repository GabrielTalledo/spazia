// Ciclo de vida común de los fondos (FE-206): elige la escena, la redibuja al cambiar tamaño o color y la deja quieta
// con movimiento reducido (sistema o preferencia) o con la pestaña oculta. Fragmento diferido, con sus estilos.
import type { BackdropId } from "../theme/prefs";
import "./backdrops.css";
import { contours } from "./contours";
import { nodes } from "./nodes";
import { daylight, halos } from "./sky";

export interface Scene {
  /** Fotogramas por segundo de las escenas de lienzo; sin él, anima el CSS. */
  fps?: number;
  /** Dibuja el instante `t` (segundos) con el tamaño actual del contenedor. */
  draw?: (t: number) => void;
  /** Vuelve a leer el color de acento. */
  recolor?: () => void;
  dispose?: () => void;
}

const SCENES: Partial<Record<BackdropId, (host: HTMLElement) => Scene>> = { nodes, contours, halos, daylight };

export function paint(id: BackdropId, host: HTMLElement): () => void {
  const create = SCENES[id];
  if (!create) return () => undefined;
  host.classList.add("sp-art", `sp-${id}`);
  const scene = create(host);
  const reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
  const root = document.documentElement;
  let frame = 0;
  let last = 0;
  let clock = 3; // Arranca con la escena ya poblada, para que el fotograma fijo se vea completo.

  const draw = () => scene.draw?.(clock);
  const tick = (now: number) => {
    frame = requestAnimationFrame(tick);
    const elapsed = now - last;
    if (elapsed < 1000 / (scene.fps ?? 30) - 2) return;
    last = now;
    clock += Math.min(elapsed, 100) / 1000;
    draw();
  };
  const sync = () => {
    cancelAnimationFrame(frame);
    const running = !document.hidden && !reduced.matches && root.dataset.motion !== "reduced";
    host.toggleAttribute("data-running", running);
    draw();
    if (running && scene.fps) {
      last = performance.now();
      frame = requestAnimationFrame(tick);
    }
  };

  const size = new ResizeObserver(draw);
  size.observe(host);
  const look = new MutationObserver(() => {
    scene.recolor?.();
    sync();
  });
  look.observe(root, { attributes: true, attributeFilter: ["data-accent", "data-mode", "data-motion"] });
  document.addEventListener("visibilitychange", sync);
  reduced.addEventListener("change", sync);
  scene.recolor?.();
  sync();

  return () => {
    cancelAnimationFrame(frame);
    size.disconnect();
    look.disconnect();
    document.removeEventListener("visibilitychange", sync);
    reduced.removeEventListener("change", sync);
    scene.dispose?.();
    host.replaceChildren();
    host.removeAttribute("data-running");
    host.classList.remove("sp-art", `sp-${id}`);
  };
}
