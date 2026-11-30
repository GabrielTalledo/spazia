// Red de nodos (FE-206): malla de sensores con pulsos que viajan de vez en cuando entre dos nodos. Adaptado del fondo
// del prototipo (IotBackdrop): de SVG a lienzo, con deriva lenta, pausas entre pulsos y un anillo al llegar.
import type { Scene } from "./engine";

const NODES = [
  [90, 110], [260, 70], [430, 150], [620, 80], [800, 140], [930, 60], [150, 300], [340, 260], [520, 330],
  [700, 280], [880, 340], [60, 500], [250, 470], [450, 520], [640, 470], [830, 530], [950, 450],
] as const; // prettier-ignore

const LINKS = [
  [0, 1], [1, 2], [2, 3], [3, 4], [4, 5], [0, 6], [1, 7], [2, 7], [3, 9], [4, 9], [4, 10], [6, 7], [7, 8],
  [8, 9], [9, 10], [6, 11], [6, 12], [7, 12], [8, 13], [8, 14], [9, 14], [10, 15], [10, 16], [12, 13],
  [13, 14], [14, 15],
] as const; // prettier-ignore

/** Pulsos: [enlace, segundos de viaje, desfase]. */
const PULSES = [
  [2, 5, 0], [8, 6, 1.4], [15, 7, 0.6], [6, 5.5, 2.2], [20, 6.5, 3], [12, 4.8, 0.9], [24, 7.5, 2.6],
  [4, 5.2, 3.8],
] as const; // prettier-ignore

export function nodes(host: HTMLElement): Scene {
  const canvas = host.appendChild(document.createElement("canvas"));
  const ctx = canvas.getContext("2d");
  let color = "";

  function draw(t: number) {
    if (!ctx) return;
    const width = host.clientWidth;
    const height = host.clientHeight;
    const ratio = Math.min(window.devicePixelRatio || 1, 1.5);
    if (canvas.width !== Math.round(width * ratio) || canvas.height !== Math.round(height * ratio)) {
      canvas.width = Math.round(width * ratio);
      canvas.height = Math.round(height * ratio);
    }
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
    ctx.clearRect(0, 0, width, height);
    // Cubre el lienzo recortando lo que sobra, como una imagen de fondo.
    const scale = Math.max(width / 1000, height / 600);
    const points = NODES.map(([x, y], i) => [
      (width - 1000 * scale) / 2 + (x + Math.sin(t * 0.25 + i * 1.7) * 12) * scale,
      (height - 600 * scale) / 2 + (y + Math.cos(t * 0.2 + i * 2.3) * 12) * scale,
    ]);
    const circle = (x: number, y: number, radius: number) => {
      ctx.beginPath();
      ctx.arc(x, y, radius, 0, Math.PI * 2);
    };
    // Cada punto reemplaza lo que tapa: así las opacidades no se suman y el contraste del texto se mantiene.
    const spot = (x: number, y: number, radius: number, alpha: number) => {
      circle(x, y, radius);
      ctx.globalCompositeOperation = "destination-out";
      ctx.globalAlpha = 1;
      ctx.fill();
      ctx.globalCompositeOperation = "source-over";
      ctx.globalAlpha = alpha;
      ctx.fill();
    };
    ctx.strokeStyle = color;
    ctx.fillStyle = color;
    ctx.lineWidth = 1;
    ctx.globalAlpha = 0.14;
    ctx.beginPath();
    for (const [a, b] of LINKS) {
      ctx.moveTo(points[a][0], points[a][1]);
      ctx.lineTo(points[b][0], points[b][1]);
    }
    ctx.stroke();
    for (const [x, y] of points) spot(x, y, Math.max(2, 4.5 * scale), 0.15);
    for (const [link, travel, offset] of PULSES) {
      const k = ((t + offset) % (travel * 1.7)) / travel;
      const [a, b] = LINKS[link];
      if (k < 1) {
        const x = points[a][0] + (points[b][0] - points[a][0]) * k;
        const y = points[a][1] + (points[b][1] - points[a][1]) * k;
        const glow = Math.sin(Math.PI * k);
        spot(x, y, Math.max(4, 9 * scale), 0.08 * glow);
        spot(x, y, Math.max(2, 3.5 * scale), 0.15 * glow);
      } else if (k < 1.35) {
        const wave = (k - 1) / 0.35;
        ctx.globalAlpha = 0.15 * (1 - wave);
        circle(points[b][0], points[b][1], Math.max(3, (6 + 16 * wave) * scale));
        ctx.stroke();
      }
    }
  }

  return {
    fps: 30,
    draw,
    recolor: () => {
      color = getComputedStyle(host).color;
    },
  };
}
