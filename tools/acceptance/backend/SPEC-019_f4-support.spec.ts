// SPEC-019..024 · Apoyo común de los escenarios de F4 (no contiene pruebas).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad.
// Compuerta por funcionalidad: un escenario de F4 queda «pendiente» mientras su funcionalidad no esté implementada.
// El verificador de cada lote ejecuta con ACCEPT_F4=FE-xx,FE-yy (las de su lote); el lote 08 y la compuerta de fase, con ACCEPT_F4=all.
// Sin la variable, el escenario se omite con el motivo «pendiente de implementación» y no rompe la CI de los lotes previos.
import { spawnSync } from "node:child_process";
import { join } from "node:path";
import assert from "node:assert/strict";
import { api, actor, run, type Actor, type Core } from "./SPEC-006_ingest-support.spec.ts";

export const ROOT4 = join(import.meta.dirname, "..", "..", "..");

export function f4Pending(fe: string): string | false {
  const v = (process.env.ACCEPT_F4 ?? "").split(",").map((s) => s.trim().toUpperCase());
  return v.includes("ALL") || v.includes(fe.toUpperCase()) ? false : `${fe}: pendiente de implementación (ACCEPT_F4 no la incluye)`;
}
export const skipOf = (fe: string, env: string | false): string | false => f4Pending(fe) || env;

/** Errores de un documento frente a un esquema de contracts/ (por $id); 0 = válido. */
export function schemaErrors(schemaId: string, doc: unknown): number {
  const code = `
import json, pathlib, sys
from jsonschema import Draft202012Validator
from referencing import Registry, Resource
root = pathlib.Path(sys.argv[1])
schemas = [json.loads(p.read_text(encoding="utf-8")) for p in (root / "schemas").glob("*.schema.json")]
registry = Registry().with_resources((s["$id"], Resource.from_contents(s)) for s in schemas)
by_id = {s["$id"]: s for s in schemas}
d = json.load(sys.stdin)
print(len(list(Draft202012Validator(by_id[sys.argv[2]], registry=registry).iter_errors(d["doc"]))))
`;
  const r = spawnSync(process.env.PYTHON ?? "python", ["-X", "utf8", "-c", code, join(ROOT4, "contracts"), schemaId], { input: JSON.stringify({ doc }), encoding: "utf-8" });
  if (r.status !== 0) throw new Error(`validador: ${r.stderr}`);
  return Number(r.stdout.trim());
}

/** Todos los números que aparecen en un valor JSON (para comprobar que una figura no inventa cifras). */
export function numbersOf(v: unknown, out: number[] = []): number[] {
  if (typeof v === "number") out.push(v);
  else if (Array.isArray(v)) v.forEach((x) => numbersOf(x, out));
  else if (v && typeof v === "object") Object.values(v).forEach((x) => numbersOf(x, out));
  return out;
}

export const hasMarkup = (s: string) => /<\s*\/?\s*[a-z][^>]*>|https?:\/\/|javascript:|\]\(/i.test(s);

/** Cuerpo de una consulta guiada para un espacio. */
export const gq = (spaceId: string, extra: Record<string, unknown> = {}) => ({ space_id: spaceId, ...extra });

/** Interruptor de funcionalidad con restauración garantizada: devuelve la función que lo deja como estaba. */
export async function withSwitch(core: Core, adm: Actor, key: string, enabled: boolean): Promise<() => Promise<void>> {
  const before = (await api(core, "GET", "/api/v1/feature-switches", adm)).body;
  const items: any[] = before?.items ?? before ?? [];
  const prev = items.find((x) => x.switch_key === key)?.enabled ?? true;
  const r = await api(core, "PUT", `/api/v1/feature-switches/${key}`, adm, { enabled });
  if (r.status >= 300) throw new Error(`no se pudo cambiar el interruptor ${key}: ${r.status}`);
  return async () => { await api(core, "PUT", `/api/v1/feature-switches/${key}`, adm, { enabled: prev }); };
}

export const adminMfa = () => actor("admin", [], { mfa: true });
export const isoDay = (ms: number) => new Date(ms).toISOString().slice(0, 10);

/** Ejecuta SQL de preparación (confirmado) y exige que no falle. */
export function sqlRun(sql: string): void {
  const r = run(sql);
  assert.equal(r.status, 0, `SQL de preparación falló: ${r.err.slice(0, 300)}`);
}
