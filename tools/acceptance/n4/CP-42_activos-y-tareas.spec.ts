// CP-42 · FE-26 · Registro de activos y enlace con tareas del mismo espacio (SPEC-030 R1-R4; INV-05, DLT-017, DLT-037).
// Escenario protegido: lo escribe y mantiene `qa`. Requiere las rutas de tareas del tablero (LOTE-F5-06).
// Compuerta: ACCEPT_F5=CP-42 (o all). Presupuesto: ≤ 4 min.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, actor, api, run, scalar, ALWAYS_OPEN } from "../backend/SPEC-006_ingest-support.spec.ts";
import { skipOf, enabled, boot, num, brief, adminMfa, GHOST, type Rig } from "./SPEC-030_n4-support.spec.ts";

const SKIP = skipOf("CP-42");
let rig: Rig;
before(async () => { if (enabled("CP-42")) rig = await boot(); });
after(() => rig?.stop());

test("CP-42 · FE-26 · el activo se enlaza solo con tareas de su espacio y su ficha las lista", { skip: SKIP, timeout: 200_000 }, async () => {
  const site = (status: "active" | "draft") => seedSite({ status, openingHours: ALWAYS_OPEN });
  const a = site("active"), b = site("active"), d = site("draft");
  const op = actor("operator", [a.spaceId]), adm = adminMfa();
  const assets = (s: string) => `/api/v1/spaces/${s}/assets`, items = (s: string) => `/api/v1/spaces/${s}/work-items`;
  const task = (title: string, extra: Record<string, unknown> = {}) => ({ title, status: "todo", priority: "medium", ...extra });

  assert.equal((await api(rig.core, "GET", assets(a.spaceId), actor("user"))).status, 403, "un usuario no ve el registro");
  const made = await api(rig.core, "POST", assets(a.spaceId), op, { name: "Poste 3", kind: "lighting", serial: "LUM-0003", installed_on: "2026-01-15", location_note: "Borde norte" });
  assert.equal(made.status, 201, brief(made));
  const asset = made.body.asset_id;
  assert.equal(made.body.space_id, a.spaceId);
  assert.equal(made.body.status, "active");
  assert.equal(made.body.serial, "LUM-0003");
  assert.equal((await api(rig.core, "POST", assets(a.spaceId), op, { name: "poste 3", kind: "lighting" })).status, 409, "nombre repetido en el espacio");
  assert.equal((await api(rig.core, "POST", assets(a.spaceId), op, { name: "Otro", kind: "vehicle" })).status, 400, "tipo fuera de la lista");
  assert.equal((await api(rig.core, "POST", assets(a.spaceId), op, { name: "x".repeat(121), kind: "other" })).status, 400, "nombre de más de 120");
  const foreign = await api(rig.core, "POST", assets(b.spaceId), adm, { name: "Poste 3", kind: "lighting" });
  assert.equal(foreign.status, 201, `el nombre es único por espacio: ${brief(foreign)}`);
  const assetB = foreign.body.asset_id;
  const hidden = (await api(rig.core, "POST", assets(d.spaceId), adm, { name: "Banca 1", kind: "furniture" })).body.asset_id;

  assert.equal((await api(rig.core, "POST", assets(b.spaceId), op, { name: "Ajeno", kind: "other" })).status, 403);
  assert.equal((await api(rig.core, "GET", `${assets(b.spaceId)}/${assetB}`, op)).status, 403, "activo de un espacio visible ajeno");
  assert.equal((await api(rig.core, "GET", `${assets(d.spaceId)}/${hidden}`, op)).status, 404, "espacio invisible");
  assert.equal((await api(rig.core, "GET", `${assets(a.spaceId)}/${GHOST}`, op)).status, 404, "inexistente");
  assert.equal((await api(rig.core, "GET", `${assets(a.spaceId)}/${assetB}`, op)).status, 404, "activo ajeno bajo la ruta propia");

  const t1 = await api(rig.core, "POST", items(a.spaceId), op, task("Cambiar lámpara", { asset_id: asset }));
  assert.equal(t1.status, 201, brief(t1));
  assert.equal(t1.body.asset_id, asset);
  await new Promise((r) => setTimeout(r, 1100));
  const t2 = await api(rig.core, "POST", items(a.spaceId), op, task("Pintar poste"));
  assert.equal(t2.status, 201, brief(t2));
  const link = await api(rig.core, "PATCH", `${items(a.spaceId)}/${t2.body.work_item_id}`, op, task("Pintar poste", { asset_id: asset }));
  assert.equal(link.status, 200, brief(link));
  assert.equal(link.body.asset_id, asset);

  const count = () => num(`SELECT count(*) FROM work_item WHERE space_id='${a.spaceId}'`);
  const n = count();
  const wrong = await api(rig.core, "POST", items(a.spaceId), op, task("Con activo ajeno", { asset_id: assetB }));
  assert.equal(wrong.status, 422, brief(wrong));
  assert.match(`${wrong.body.title} ${wrong.body.detail} ${JSON.stringify(wrong.body.errors ?? "")}`, /no pertenece a este espacio/);
  assert.equal(count(), n, "no se crea la tarea");
  for (const who of [op, adm]) {
    const r = await api(rig.core, "PATCH", `${items(a.spaceId)}/${t1.body.work_item_id}`, who, task("Cambiada", { asset_id: assetB }));
    assert.equal(r.status, 422, brief(r));
  }
  const row = scalar(`SELECT title || '|' || asset_id::text FROM work_item WHERE work_item_id='${t1.body.work_item_id}'`);
  assert.equal(row, `Cambiar lámpara|${asset}`, "la tarea no cambia");
  const forced = run(`UPDATE work_item SET asset_id='${assetB}' WHERE work_item_id='${t1.body.work_item_id}';`);
  assert.notEqual(forced.status, 0, "la base impide enlazar un activo de otro espacio (INV-05)");

  const done = await api(rig.core, "PATCH", `${items(a.spaceId)}/${t1.body.work_item_id}`, op, { ...task("Cambiar lámpara", { asset_id: asset }), status: "done" });
  assert.equal(done.status, 200, brief(done));
  const sheet = await api(rig.core, "GET", `${assets(a.spaceId)}/${asset}`, op);
  assert.equal(sheet.status, 200, brief(sheet));
  assert.deepEqual(sheet.body.work_items.map((w: any) => [w.title, w.status]), [["Pintar poste", "todo"], ["Cambiar lámpara", "done"]], "de la más reciente a la más antigua");
  assert.ok("closed_at" in sheet.body, "campo que el contrato exige en la ficha");

  const retire = await api(rig.core, "PATCH", `${assets(a.spaceId)}/${asset}`, op, { status: "retired" });
  assert.equal(retire.status, 200, brief(retire));
  const late = await api(rig.core, "POST", items(a.spaceId), op, task("Sobre activo retirado", { asset_id: asset }));
  assert.equal(late.status, 422, brief(late));
  assert.equal(count(), n);
  assert.equal((await api(rig.core, "GET", `${assets(a.spaceId)}/${asset}`, op)).body.work_items.length, 2, "el historial se conserva");
  const retired = await api(rig.core, "GET", `${assets(a.spaceId)}?status=retired`, op);
  assert.deepEqual(retired.body.items.map((x: any) => x.asset_id), [asset]);
  assert.equal((await api(rig.core, "DELETE", `${assets(a.spaceId)}/${asset}`, adm)).status >= 400, true, "los activos no se borran");
  assert.equal(num(`SELECT count(*) FROM asset WHERE asset_id='${asset}'`), 1);
});
