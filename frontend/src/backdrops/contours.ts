// Curvas de nivel (FE-206): isolíneas de un relieve que cambia muy despacio, como un mapa topográfico. Adaptado del
// fondo «Topography» de React Bits (licencia en LICENSE-react-bits.txt): ruido de gradiente con deformación de dominio, reducido a un solo color y sin librerías.
// Sin soporte gráfico queda el fondo liso.
import type { Scene } from "./engine";

const VERTEX = `#version 300 es
void main() {
  vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
  gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}`;

const FRAGMENT = `#version 300 es
precision highp float;
uniform vec3 color;
uniform float time;
out vec4 pixel;

vec2 slope(ivec2 p) {
  uint h = uint(p.x) * 1597334673u ^ uint(p.y) * 3812015801u;
  h *= 2654435769u;
  float angle = float(h >> 8u) * (6.2831853 / 16777216.0);
  return vec2(cos(angle), sin(angle));
}
float noise(vec2 p) {
  ivec2 i = ivec2(floor(p));
  vec2 f = fract(p);
  vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
  float low = mix(dot(slope(i), f), dot(slope(i + ivec2(1, 0)), f - vec2(1.0, 0.0)), u.x);
  float high = mix(dot(slope(i + ivec2(0, 1)), f - vec2(0.0, 1.0)), dot(slope(i + ivec2(1, 1)), f - vec2(1.0)), u.x);
  return mix(low, high, u.y);
}
void main() {
  vec2 p = gl_FragCoord.xy / 360.0;
  float drift = time * 0.025;
  vec2 warp = vec2(noise(p * 0.42 + drift), noise(p * 0.42 + vec2(5.2, 1.3) - drift)) * 0.8;
  vec2 q = p + warp;
  mat2 turn = mat2(1.6, 1.2, -1.2, 1.6);
  float height = noise(q) * 0.55 + noise(turn * q + vec2(3.1, 7.7) + drift) * 0.15
    + noise(turn * turn * q - drift) * 0.04;
  float level = height * 14.0;
  float index = floor(level + 0.5);
  float distance = abs(level - index) / max(fwidth(level), 0.0001);
  bool major = mod(index, 5.0) == 0.0;
  float line = 1.0 - smoothstep(0.35, major ? 1.8 : 1.25, distance);
  float alpha = line * (major ? 0.15 : 0.1);
  pixel = vec4(color * alpha, alpha);
}`;

/** Canales 0..1 de cualquier color CSS, leídos de un lienzo de un píxel. */
function channels(value: string): [number, number, number] {
  const probe = document.createElement("canvas").getContext("2d", { willReadFrequently: true });
  if (!probe) return [0.5, 0.5, 0.5];
  probe.fillStyle = value;
  probe.fillRect(0, 0, 1, 1);
  const [r, g, b] = probe.getImageData(0, 0, 1, 1).data;
  return [r / 255, g / 255, b / 255];
}

export function contours(host: HTMLElement): Scene {
  const canvas = host.appendChild(document.createElement("canvas"));
  const gl = canvas.getContext("webgl2", { antialias: false, powerPreference: "low-power" });
  const program = gl?.createProgram();
  if (!gl || !program) return {};
  for (const [kind, source] of [
    [gl.VERTEX_SHADER, VERTEX],
    [gl.FRAGMENT_SHADER, FRAGMENT],
  ] as const) {
    const shader = gl.createShader(kind);
    if (!shader) return {};
    gl.shaderSource(shader, source);
    gl.compileShader(shader);
    gl.attachShader(program, shader);
  }
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) return {};
  gl.useProgram(program);
  const color = gl.getUniformLocation(program, "color");
  const time = gl.getUniformLocation(program, "time");

  return {
    fps: 20,
    draw: (t) => {
      // Un píxel de lienzo por píxel CSS: las líneas son suaves y así cuesta menos en pantallas densas.
      if (canvas.width !== host.clientWidth || canvas.height !== host.clientHeight) {
        canvas.width = host.clientWidth;
        canvas.height = host.clientHeight;
        gl.viewport(0, 0, canvas.width, canvas.height);
      }
      gl.uniform1f(time, t);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
    },
    recolor: () => gl.uniform3fv(color, channels(getComputedStyle(host).color)),
    dispose: () => gl.getExtension("WEBGL_lose_context")?.loseContext(),
  };
}
