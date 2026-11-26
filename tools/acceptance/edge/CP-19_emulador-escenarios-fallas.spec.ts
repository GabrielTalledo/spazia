// CP-19 · SPEC-006 R35 (FE-63, RF-29, 02 §8.4, D-06) · Emulador: flota, escenarios, fallas, reloj y réplica de pantalla. Escenario protegido (lo mantiene `qa`).
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/edge/CP-19_emulador-escenarios-fallas.spec.ts
// Frontera S/R: S. Cifras con la etiqueta «MEDIDO (reloj acelerado, datos sintéticos)» (DLT-022). Interfaces: contrato del lote, «Escenarios protegidos».
import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { runEmu, readNode, files, minutes, kindOf, epoch, tempMean, countMean, startUi, call, waitUntil, sleep } from "./SPEC-006_emulador-support.spec.ts";

const withOut = async <T>(f: (out: string) => T | Promise<T>): Promise<T> => {
  const d = mkdtempSync(join(tmpdir(), "spazia-emu-"));
  try { return await f(d); } finally { rmSync(d, { recursive: true, force: true }); }
};
const MIN = 60_000;

test("CP-19 · la línea de mando de siempre sigue igual: 3 nodos, 5 minutos, un archivo por nodo", () => withOut((out) => {
  const r = runEmu(["--nodes", "3", "--minutes", "5", "--seed", "1", "--out", out]);
  assert.equal(r.rc, 0, r.out.slice(-400));
  assert.deepEqual(files(out), ["emu-node-01.jsonl", "emu-node-02.jsonl", "emu-node-03.jsonl"]);
  assert.match(r.out, /3 nodos emulados/);
  for (let n = 1; n <= 3; n++) assert.ok(minutes(readNode(out, n)).length >= 4, `nodo ${n} sin lecturas`);
}));

test("CP-19 · misma semilla, misma serie; otra semilla, otra serie", () => withOut((out) => {
  const series = (seed: string, sub: string) => {
    const o = join(out, sub);
    assert.equal(runEmu(["--nodes", "2", "--minutes", "30", "--seed", seed, "--scenario", "heat_wave", "--out", o]).rc, 0);
    return [1, 2].map((n) => JSON.stringify(minutes(readNode(o, n)).map((e) => [e.ts, e.values]))
      + JSON.stringify(readNode(o, n).filter((m) => kindOf(m) === "occupancy").map((m) => m.payload.counts.map((c: any) => c.count))));
  };
  const a = series("7", "a"), b = series("7", "b"), c = series("8", "c");
  assert.deepEqual(a, b, "con la misma semilla la serie difiere");
  assert.notEqual(a[0], c[0], "con otra semilla la serie es idéntica");
}));

test("CP-19 · escenarios: ola de calor más cálida, nublado con menos UV, pico y evento con más gente que el día normal", () => withOut((out) => {
  const run = (sc: string) => {
    const o = join(out, sc);
    const r = runEmu(["--nodes", "1", "--minutes", "90", "--seed", "3", "--scenario", sc, "--out", o]);
    assert.equal(r.rc, 0, `${sc}: ${r.out.slice(-300)}`);
    return readNode(o, 1);
  };
  const normal = run("normal_day"), heat = run("heat_wave"), cloud = run("overcast"), peak = run("occupancy_peak"), ev = run("event");
  assert.ok(tempMean(heat) - tempMean(normal) >= 3, `ola de calor ${tempMean(heat)} vs normal ${tempMean(normal)}`);
  assert.ok(tempMean(normal, "uv_index") - tempMean(cloud, "uv_index") >= 1.5, `nublado ${tempMean(cloud, "uv_index")} vs normal ${tempMean(normal, "uv_index")}`);
  assert.ok(countMean(peak) > countMean(normal) * 1.3, `pico ${countMean(peak)} vs normal ${countMean(normal)}`);
  assert.ok(countMean(ev) > countMean(normal) * 1.3, `evento ${countMean(ev)} vs normal ${countMean(normal)}`);
}));

test("CP-19 · escenario desconocido y flota de 51 se rechazan con mensaje y sin salida; 50 es válido", () => withOut((out) => {
  const bad = runEmu(["--nodes", "1", "--minutes", "1", "--scenario", "no_existe", "--out", out]);
  assert.notEqual(bad.rc, 0); assert.ok(bad.out.trim().length > 0);
  const big = runEmu(["--nodes", "51", "--minutes", "1", "--out", out]);
  assert.notEqual(big.rc, 0); assert.match(big.out, /50/); assert.deepEqual(files(out), []);
  assert.equal(runEmu(["--nodes", "50", "--minutes", "2", "--out", join(out, "ok")]).rc, 0, "50 nodos debe ser válido");
}));

// Las siete fallas de 02 §8.4: cada una con su efecto en el nodo 1 y sin tocar al nodo 2 (control); el nodo vuelve a la normalidad.
const FALLA = (f: string, out: string) => ["--nodes", "2", "--minutes", "30", "--seed", "5", "--fault", f, "--out", out];
const t0Of = (out: string) => minutes(readNode(out, 2))[0].ts;

test("CP-19 · falla duplicados: se repite algún msg_id solo en el nodo afectado", () => withOut((out) => {
  assert.equal(runEmu(FALLA("duplicates:node=1:start=10:duration=5", out)).rc, 0);
  const dup = (n: number) => { const ids = readNode(out, n).map((m) => m.payload.msg_id); return ids.length - new Set(ids).size; };
  assert.ok(dup(1) >= 1, "sin ids repetidos en el nodo 1"); assert.equal(dup(2), 0);
}));

test("CP-19 · falla nulos: alguna variable con n = 0 (no todas) en la ventana, y todas con dato después", () => withOut((out) => {
  assert.equal(runEmu(FALLA("nulls:node=1:start=10:duration=5", out)).rc, 0);
  const t0 = t0Of(out), inWin = (ts: number) => ts >= t0 + 11 * MIN && ts < t0 + 14 * MIN;
  const m = minutes(readNode(out, 1));
  const nulls = (e: (typeof m)[0]) => Object.values(e.values).filter((s) => s.n === 0).length;
  const win = m.filter((e) => inWin(e.ts));
  assert.ok(win.length > 0 && win.every((e) => nulls(e) >= 1 && nulls(e) < Object.keys(e.values).length), "en la ventana debe faltar alguna variable, no todas");
  assert.ok(m.filter((e) => e.ts >= t0 + 20 * MIN).every((e) => nulls(e) === 0), "tras la ventana vuelven todas");
}));

test("CP-19 · falla de sensor: todas las variables sin dato en la ventana, con evento del agente, y se recupera", () => withOut((out) => {
  assert.equal(runEmu(FALLA("sensor_failure:node=1:start=10:duration=5", out)).rc, 0);
  const t0 = t0Of(out), m = minutes(readNode(out, 1)).filter((e) => e.ts >= t0 + 11 * MIN && e.ts < t0 + 14 * MIN);
  assert.ok(m.length > 0 && m.every((e) => Object.values(e.values).every((s) => s.n === 0)), "debe haber sin dato en todas las variables");
  const ev = (n: number) => readNode(out, n).filter((x) => kindOf(x) === "event").length;
  assert.ok(ev(1) > ev(2), `el agente debe avisar el fallo con un evento (nodo 1: ${ev(1)}, control: ${ev(2)})`);
  assert.ok(minutes(readNode(out, 1)).filter((e) => e.ts >= t0 + 20 * MIN).every((e) => Object.values(e.values).every((s) => s.n > 0)));
}));

test("CP-19 · falla huecos: los minutos de la ventana no existen en el nodo 1 y sí en el control", () => withOut((out) => {
  assert.equal(runEmu(FALLA("gaps:node=1:start=10:duration=5", out)).rc, 0);
  const t0 = t0Of(out), have = (n: number) => new Set(minutes(readNode(out, n)).map((e) => e.ts));
  const h1 = have(1), h2 = have(2);
  const win = [11, 12, 13].map((k) => t0 + k * MIN);
  assert.ok(win.every((t) => !h1.has(t)), "faltan minutos en la ventana"); assert.ok(win.every((t) => h2.has(t)));
  assert.ok(h1.has(t0 + 20 * MIN), "tras la ventana vuelve a haber minutos");
}));

test("CP-19 · falla desfase de reloj: sent_at se desplaza respecto del minuto que lleva", () => withOut((out) => {
  assert.equal(runEmu(FALLA("clock_skew:node=1:start=10:duration=5:offset_s=600", out)).rc, 0);
  const lag = (n: number) => Math.max(...readNode(out, n).filter((m) => kindOf(m) === "readings")
    .map((m) => Math.abs(epoch(m.payload.sent_at) - Math.max(...m.payload.readings.map((e: any) => epoch(e.ts))))));
  assert.ok(lag(1) - lag(2) >= 300 * 1000, `desfase observado ${lag(1) - lag(2)} ms`);
}));

test("CP-19 · falla ráfaga: el nodo 1 publica muchos más mensajes que el control y luego vuelve a la cadencia normal", () => withOut((out) => {
  assert.equal(runEmu(FALLA("burst:node=1:start=10:duration=1:rate=20", out)).rc, 0);
  const c1 = readNode(out, 1).length, c2 = readNode(out, 2).length;
  assert.ok(c1 - c2 >= 100, `mensajes extra ${c1 - c2}`);
  const t0 = t0Of(out);
  const after = (n: number) => readNode(out, n).filter((m) => epoch(m.payload.sent_at) >= t0 + 20 * MIN).length;
  assert.ok(Math.abs(after(1) - after(2)) <= 3, "tras la ráfaga la cadencia vuelve a ser la normal");
}));

test("CP-19 · falla desconexión: la cola se entrega al volver, sin pérdida ni repetidos", () => withOut((out) => {
  assert.equal(runEmu(FALLA("disconnect:node=1:start=10:duration=5", out)).rc, 0);
  const t = (n: number) => [...new Set(minutes(readNode(out, n)).map((e) => e.ts))].sort();
  assert.deepEqual(t(1), t(2), "el nodo 1 debe cubrir los mismos minutos que el control");
  const ids = readNode(out, 1).map((m) => m.payload.msg_id); assert.equal(ids.length, new Set(ids).size);
}));

test("CP-19 · reloj: 60× recorre 3 minutos del emulador en unos 3 s reales; 1× en 60 s; fuera de 1 a 60 se rechaza", { timeout: 200_000 }, () => withOut((out) => {
  const f = runEmu(["--nodes", "1", "--minutes", "3", "--speed", "60", "--out", join(out, "a")]);
  assert.equal(f.rc, 0, f.out.slice(-300)); assert.ok(f.ms >= 2500 && f.ms < 12_000, `60×: ${f.ms} ms`);
  const s = runEmu(["--nodes", "1", "--minutes", "1", "--speed", "1", "--out", join(out, "b")], 150_000);
  assert.equal(s.rc, 0); assert.ok(s.ms >= 55_000, `1×: ${s.ms} ms`);
  assert.notEqual(runEmu(["--nodes", "1", "--minutes", "1", "--speed", "61", "--out", join(out, "c")]).rc, 0);
}));

test("CP-19 · reenvío histórico: --backfill 1 genera minutos pasados con reason backfill, nunca futuros", { timeout: 300_000 }, () => withOut((out) => {
  const r = runEmu(["--nodes", "1", "--backfill", "1", "--out", out], 280_000);
  assert.equal(r.rc, 0, r.out.slice(-300));
  const msgs = readNode(out, 1).filter((m) => kindOf(m) === "readings");
  assert.ok(msgs.length > 0 && msgs.every((m) => m.payload.reason === "backfill"));
  const ts = minutes(msgs).map((e) => e.ts), now = Date.now();
  assert.ok(Math.max(...ts) <= now, "hay minutos en el futuro");
  assert.ok(ts.length >= 1400 && now - Math.min(...ts) >= 23 * 3600_000, `cobertura ${ts.length} minutos`);
}));

test("CP-19 · interfaz: sin token 401, solo 127.0.0.1, flota de 3 con escenario, desconexión en vivo y réplica de pantalla", { timeout: 180_000 }, () => withOut(async (out) => {
  const ui = await startUi(["--port", "0", "--out", out]);
  try {
    assert.match(ui.base, /^http:\/\/127\.0\.0\.1:\d+$/, "por defecto solo 127.0.0.1");
    for (const [m, p] of [["GET", "/"], ["GET", "/api/fleet"], ["POST", "/api/fleet"], ["POST", "/api/faults"]] as const) {
      assert.equal((await call(ui, m, p, m === "POST" ? {} : undefined, null)).status, 401, `${m} ${p} sin token`);
      assert.equal((await call(ui, m, p, m === "POST" ? {} : undefined, "otro")).status, 401, `${m} ${p} con token ajeno`);
    }
    const page = await call(ui, "GET", "/");
    assert.equal(page.status, 200);
    assert.ok(!/(src|href)="https?:\/\//i.test(page.text), "la página no debe cargar recursos externos");
    for (const term of ["simulado", "sintético", "prueba"]) assert.ok(!new RegExp(term, "i").test(page.text.replace(/<script[\s\S]*?<\/script>/gi, "")), `término vetado en la interfaz: ${term}`);
    assert.equal((await call(ui, "POST", "/api/fleet", { nodes: 51 })).status, 422);
    assert.equal((await call(ui, "POST", "/api/fleet", { nodes: 3, scenario: "heat_wave", seed: 4 })).status, 201);
    assert.equal((await call(ui, "POST", "/api/speed", { factor: 60 })).status, 200);
    const fleet = async () => (await call(ui, "GET", "/api/fleet")).json?.nodes as { alias: string; state: string }[];
    const f0 = await fleet(); assert.equal(f0.length, 3);
    assert.ok(f0.every((n) => !/^[0-9a-f]{8}-[0-9a-f]{4}-/.test(n.alias) && !/emu-node/.test(n.alias)), "la interfaz muestra alias, no identificadores");

    const ws = new WebSocket(`${ui.base.replace("http", "ws")}/ws?token=${ui.token}`);
    const events: any[] = [];
    ws.onmessage = (e) => { try { events.push(JSON.parse(String(e.data))); } catch { /* binario */ } };
    await waitUntil("réplica de pantalla", () => events, (ev) => ev.some((x) => x.type === "display" && x.node === 1), 20_000);
    const d = events.find((x) => x.type === "display" && x.node === 1);
    assert.equal(d.width, 128); assert.equal(d.height, 64);
    const bytes = Buffer.from(d.frame, "base64"); assert.equal(bytes.length, 128 * 64 / 8);
    assert.ok(bytes.some((b) => b !== 0), "la réplica no debe estar vacía");

    assert.equal((await call(ui, "POST", "/api/faults", { kind: "disconnect", node: 1, start_s: 0, duration_s: 600 })).status, 202);
    await waitUntil("nodo 1 desconectado", fleet, (f) => f[0].state === "disconnected" && f[1].state === "connected", 15_000);
    assert.ok(events.some((x) => x.type === "state" && x.node === 1 && x.state === "disconnected"), "el cambio debe llegar en vivo por el WebSocket");
    await waitUntil("nodo 1 de vuelta", fleet, (f) => f.every((n) => n.state === "connected"), 30_000);
    await sleep(3000);
    const m1 = minutes(readNode(out, 1)).map((e) => e.ts), m2 = new Set(minutes(readNode(out, 2)).map((e) => e.ts));
    assert.ok(m1.length > 8, "el nodo 1 entregó su cola al volver");
    assert.ok(m1.every((t) => m2.has(t) || t > Math.max(...m2)), "sin minutos propios fuera de la serie");
    ws.close();
  } finally { ui.stop(); }
}));
