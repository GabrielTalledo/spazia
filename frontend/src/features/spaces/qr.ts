// Codificador de códigos QR (ISO/IEC 18004) para el enlace del espacio (FE-41, DLT-019): modo byte, corrección M,
// versiones 1 a 10 y la máscara de menor penalización. Propio para no sumar dependencias al paquete; puro y probado.
const ECC_M = [0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26];
const BLOCKS_M = [0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5];
const MAX_VERSION = 10;

type Matrix = boolean[][];

function rawModules(v: number): number {
  let n = (16 * v + 128) * v + 64;
  if (v >= 2) {
    const a = Math.floor(v / 7) + 2;
    n -= (25 * a - 10) * a - 55;
    if (v >= 7) n -= 36;
  }
  return n;
}

const dataCodewords = (v: number) => Math.floor(rawModules(v) / 8) - ECC_M[v] * BLOCKS_M[v];

function gfMul(x: number, y: number): number {
  let z = 0;
  for (let i = 7; i >= 0; i--) {
    z = (z << 1) ^ ((z >>> 7) * 0x11d);
    z ^= ((y >>> i) & 1) * x;
  }
  return z & 0xff;
}

function rsDivisor(grado: number): number[] {
  const r = new Array<number>(grado).fill(0);
  r[grado - 1] = 1;
  let raiz = 1;
  for (let i = 0; i < grado; i++) {
    for (let j = 0; j < grado; j++) {
      r[j] = gfMul(r[j], raiz);
      if (j + 1 < grado) r[j] ^= r[j + 1];
    }
    raiz = gfMul(raiz, 0x02);
  }
  return r;
}

function rsRemainder(datos: readonly number[], divisor: readonly number[]): number[] {
  const r = new Array<number>(divisor.length).fill(0);
  for (const b of datos) {
    const factor = b ^ (r.shift() ?? 0);
    r.push(0);
    divisor.forEach((d, i) => (r[i] ^= gfMul(d, factor)));
  }
  return r;
}

/** Bits de datos: modo byte, longitud, contenido, terminador y relleno hasta la capacidad de la versión. */
function encodeData(bytes: Uint8Array, v: number): number[] {
  const bits: number[] = [];
  const push = (valor: number, n: number) => {
    for (let i = n - 1; i >= 0; i--) bits.push((valor >>> i) & 1);
  };
  push(0b0100, 4);
  push(bytes.length, v <= 9 ? 8 : 16);
  bytes.forEach((b) => push(b, 8));
  const cap = dataCodewords(v) * 8;
  push(0, Math.min(4, cap - bits.length));
  push(0, (8 - (bits.length % 8)) % 8);
  const out: number[] = [];
  for (let i = 0; i < bits.length; i += 8) out.push(bits.slice(i, i + 8).reduce((a, b) => (a << 1) | b, 0));
  for (let pad = 0xec; out.length < dataCodewords(v); pad ^= 0xec ^ 0x11) out.push(pad);
  return out;
}

/** Divide en bloques, añade la corrección Reed-Solomon y entrelaza. */
function withEcc(datos: readonly number[], v: number): number[] {
  const nBloques = BLOCKS_M[v];
  const ecc = ECC_M[v];
  const crudos = Math.floor(rawModules(v) / 8);
  const cortos = nBloques - (crudos % nBloques);
  const largoCorto = Math.floor(crudos / nBloques);
  const divisor = rsDivisor(ecc);
  const bloques: number[][] = [];
  for (let i = 0, k = 0; i < nBloques; i++) {
    const n = largoCorto - ecc + (i < cortos ? 0 : 1);
    const d = datos.slice(k, k + n);
    k += n;
    const r = rsRemainder(d, divisor);
    if (i < cortos) d.push(0);
    bloques.push([...d, ...r]);
  }
  const out: number[] = [];
  for (let i = 0; i < bloques[0].length; i++) {
    bloques.forEach((b, j) => {
      if (i !== largoCorto - ecc || j >= cortos) out.push(b[i]);
    });
  }
  return out;
}

function alignmentPositions(v: number): number[] {
  if (v === 1) return [];
  const n = Math.floor(v / 7) + 2;
  const paso = Math.ceil((v * 4 + 4) / (n * 2 - 2)) * 2;
  const r = [6];
  for (let pos = v * 4 + 10; r.length < n; pos -= paso) r.splice(1, 0, pos);
  return r;
}

class Grid {
  readonly m: Matrix;
  readonly fn: Matrix;
  readonly size: number;
  constructor(size: number) {
    this.size = size;
    this.m = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
    this.fn = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
  }
  set(x: number, y: number, dark: boolean) {
    this.m[y][x] = dark;
    this.fn[y][x] = true;
  }
}

function drawFunctionPatterns(g: Grid, v: number) {
  const s = g.size;
  for (let i = 0; i < s; i++) {
    g.set(6, i, i % 2 === 0);
    g.set(i, 6, i % 2 === 0);
  }
  for (const [cx, cy] of [
    [3, 3],
    [s - 4, 3],
    [3, s - 4],
  ]) {
    for (let dy = -4; dy <= 4; dy++)
      for (let dx = -4; dx <= 4; dx++) {
        const d = Math.max(Math.abs(dx), Math.abs(dy));
        const [x, y] = [cx + dx, cy + dy];
        if (x >= 0 && x < s && y >= 0 && y < s) g.set(x, y, d !== 2 && d !== 4);
      }
  }
  const pos = alignmentPositions(v);
  const ult = pos.length - 1;
  pos.forEach((px, i) =>
    pos.forEach((py, j) => {
      if ((i === 0 && j === 0) || (i === 0 && j === ult) || (i === ult && j === 0)) return;
      for (let dy = -2; dy <= 2; dy++)
        for (let dx = -2; dx <= 2; dx++) g.set(px + dx, py + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
    }),
  );
  drawFormat(g, 0);
  if (v >= 7) {
    let r = v;
    for (let i = 0; i < 12; i++) r = (r << 1) ^ ((r >>> 11) * 0x1f25);
    const bits = (v << 12) | r;
    for (let i = 0; i < 18; i++) {
      const bit = ((bits >>> i) & 1) === 1;
      const [a, b] = [s - 11 + (i % 3), Math.floor(i / 3)];
      g.set(a, b, bit);
      g.set(b, a, bit);
    }
  }
}

/** Bits de formato: corrección M (00) y la máscara, con su BCH y la máscara fija 0x5412. */
function drawFormat(g: Grid, mask: number) {
  const datos = mask;
  let r = datos;
  for (let i = 0; i < 10; i++) r = (r << 1) ^ ((r >>> 9) * 0x537);
  const bits = ((datos << 10) | r) ^ 0x5412;
  const bit = (i: number) => ((bits >>> i) & 1) === 1;
  const s = g.size;
  for (let i = 0; i <= 5; i++) g.set(8, i, bit(i));
  g.set(8, 7, bit(6));
  g.set(8, 8, bit(7));
  g.set(7, 8, bit(8));
  for (let i = 9; i < 15; i++) g.set(14 - i, 8, bit(i));
  for (let i = 0; i < 8; i++) g.set(s - 1 - i, 8, bit(i));
  for (let i = 8; i < 15; i++) g.set(8, s - 15 + i, bit(i));
  g.set(8, s - 8, true);
}

function drawCodewords(g: Grid, datos: readonly number[]) {
  const s = g.size;
  let i = 0;
  for (let derecha = s - 1; derecha >= 1; derecha -= 2) {
    if (derecha === 6) derecha = 5;
    for (let vert = 0; vert < s; vert++) {
      for (let j = 0; j < 2; j++) {
        const x = derecha - j;
        const y = ((derecha + 1) & 2) === 0 ? s - 1 - vert : vert;
        if (!g.fn[y][x] && i < datos.length * 8) {
          g.m[y][x] = ((datos[i >>> 3] >>> (7 - (i & 7))) & 1) === 1;
          i++;
        }
      }
    }
  }
}

const MASKS: ((x: number, y: number) => boolean)[] = [
  (x, y) => (x + y) % 2 === 0,
  (_, y) => y % 2 === 0,
  (x) => x % 3 === 0,
  (x, y) => (x + y) % 3 === 0,
  (x, y) => (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0,
  (x, y) => ((x * y) % 2) + ((x * y) % 3) === 0,
  (x, y) => (((x * y) % 2) + ((x * y) % 3)) % 2 === 0,
  (x, y) => (((x + y) % 2) + ((x * y) % 3)) % 2 === 0,
];

function applyMask(g: Grid, mask: number) {
  for (let y = 0; y < g.size; y++)
    for (let x = 0; x < g.size; x++) if (!g.fn[y][x] && MASKS[mask](x, y)) g.m[y][x] = !g.m[y][x];
}

/** Penalización de las cuatro reglas del estándar (rachas, bloques 2 × 2, patrón de buscador y balance). */
export function penalty(m: Matrix): number {
  const s = m.length;
  let p = 0;
  const lineas = [...m.map((f) => f), ...m.map((_, x) => m.map((f) => f[x]))];
  for (const l of lineas) {
    let racha = 1;
    for (let i = 1; i <= s; i++) {
      if (i < s && l[i] === l[i - 1]) racha++;
      else {
        if (racha >= 5) p += racha - 2;
        racha = 1;
      }
    }
    const txt = "0000" + l.map((b) => (b ? "1" : "0")).join("") + "0000";
    for (const patron of ["10111010000", "00001011101"]) {
      for (let k = txt.indexOf(patron); k !== -1; k = txt.indexOf(patron, k + 1)) p += 40;
    }
  }
  for (let y = 0; y < s - 1; y++)
    for (let x = 0; x < s - 1; x++) {
      const c = m[y][x];
      if (c === m[y][x + 1] && c === m[y + 1][x] && c === m[y + 1][x + 1]) p += 3;
    }
  const oscuros = m.flat().filter(Boolean).length;
  const k = Math.ceil(Math.abs(oscuros * 20 - s * s * 10) / (s * s)) - 1;
  return p + k * 10;
}

/** Matriz del código (true = módulo oscuro) para el texto; lanza si no cabe en la versión 10. */
export function encodeQr(texto: string, mascara?: number): Matrix {
  const bytes = new TextEncoder().encode(texto);
  let v = 1;
  while (v <= MAX_VERSION && 4 + (v <= 9 ? 8 : 16) + bytes.length * 8 > dataCodewords(v) * 8) v++;
  if (v > MAX_VERSION) throw new RangeError("El texto no cabe en el código");
  const codigo = withEcc(encodeData(bytes, v), v);
  const base = new Grid(v * 4 + 17);
  drawFunctionPatterns(base, v);
  drawCodewords(base, codigo);
  const probar = (k: number) => {
    const g = new Grid(base.size);
    base.m.forEach((f, y) => f.forEach((b, x) => ((g.m[y][x] = b), (g.fn[y][x] = base.fn[y][x]))));
    applyMask(g, k);
    drawFormat(g, k);
    return g.m;
  };
  if (mascara !== undefined) return probar(mascara);
  let mejor = probar(0);
  let menor = penalty(mejor);
  for (let k = 1; k < 8; k++) {
    const m = probar(k);
    const pk = penalty(m);
    if (pk < menor) [mejor, menor] = [m, pk];
  }
  return mejor;
}

/** Trazado SVG compacto (una sola ruta) con zona de silencio de 4 módulos. */
export function qrPath(m: Matrix): string {
  const partes: string[] = [];
  m.forEach((fila, y) =>
    fila.forEach((oscuro, x) => {
      if (oscuro) partes.push(`M${x + 4} ${y + 4}h1v1h-1z`);
    }),
  );
  return partes.join("");
}
