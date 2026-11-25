// INV-06 · thing_name = node_id y ubicación del nodo en el esquema (SPEC-001 R17; SPEC-006 R2 y R7; DLT-035; data-model §3.2).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/backend/INV-06_schema-thing-name-ubicacion.spec.ts
import { test } from "node:test";
import { expectRejected, expectAccepted, uuid, space, node, assignment } from "./SPEC-001_schema-support.spec.ts";

test("INV-06 · R17 · un nodo con thing_name distinto de node_id se rechaza con 23514 (ck_node_thing_name)", () => {
  expectRejected("", node(uuid(), "otro-nombre"), "23514", /ck_node_thing_name/, "alta con thing_name ajeno");
  expectRejected("", node(uuid(), uuid()), "23514", /ck_node_thing_name/, "alta con thing_name de otro uuid");
});

test("INV-06 · R17 · un nodo con thing_name = node_id se acepta", () => {
  expectAccepted("", node(uuid()), "alta correcta");
});

test("INV-06 · R17 · la actualización de thing_name también se rechaza", () => {
  const n = uuid();
  expectRejected(node(n), `UPDATE node SET thing_name = 'otro' WHERE node_id = '${n}';`, "23514", /ck_node_thing_name/, "UPDATE de thing_name");
});

const live = "tstzrange(now(), NULL)";
const fx = () => { const s = uuid(), n = uuid(); return { s, n, setup: space(s) + node(n) }; };

test("INV-06 · DLT-035 · una sola coordenada de ubicación se rechaza (par); ambas nulas o ambas presentes se aceptan", () => {
  const { s, n, setup } = fx();
  expectRejected(setup, assignment(n, s, live, "-12.04"), "23514", /ck_node_assignment_location_pair/, "solo latitud");
  expectRejected(setup, assignment(n, s, live, "NULL", "-77.03"), "23514", /ck_node_assignment_location_pair/, "solo longitud");
  expectAccepted(setup, assignment(n, s, live), "sin ubicar");
  expectAccepted(setup, assignment(n, s, live, "-12.043200", "-77.028200"), "ubicado");
});

test("INV-06 · DLT-035 · latitud fuera de -90..90 o longitud fuera de -180..180 se rechaza; los extremos se aceptan", () => {
  const { s, n, setup } = fx();
  expectRejected(setup, assignment(n, s, live, "90.000001", "0"), "23514", /ck_node_assignment_location_range/, "lat > 90");
  expectRejected(setup, assignment(n, s, live, "-90.000001", "0"), "23514", /ck_node_assignment_location_range/, "lat < -90");
  expectRejected(setup, assignment(n, s, live, "0", "180.000001"), "23514", /ck_node_assignment_location_range/, "lon > 180");
  expectRejected(setup, assignment(n, s, live, "0", "-180.000001"), "23514", /ck_node_assignment_location_range/, "lon < -180");
  expectAccepted(setup, assignment(n, s, live, "90", "180"), "extremo superior");
  expectAccepted(setup, assignment(n, s, live, "-90", "-180"), "extremo inferior");
});

test("INV-06 · DLT-035 · un periodo de asignación vacío se rechaza (ck_node_assignment_valid)", () => {
  const { s, n, setup } = fx();
  expectRejected(setup, assignment(n, s, "tstzrange(now(), now())"), "23514", /ck_node_assignment_valid/, "periodo vacío");
});
