// CP-01 · Operaciones nuevas de F5 en spazia-api, datos abiertos de la API pública y fachada SensorThings
// (SPEC-025 a SPEC-030; 04 Anexo 04-A; RNF-22/23). Escenario protegido escrito desde las tablas de operaciones de cada SPEC.
import assert from "node:assert/strict";
import { test } from "node:test";
import { atLeast, dumpApi, oasErrors, oasSchemas } from "./CP-01_f5-support.spec.ts";

const U = ["user", "operator", "admin"];
const OA = ["operator", "admin"];
const A = ["admin"];
const O = ["operator"];
const S = "/api/v1/spaces/{space_id}";
const WI = `${S}/work-items/{work_item_id}`;

// operationId → [método, ruta, roles, código de éxito] según las tablas de las SPEC.
const EXPECTED: Record<string, [string, string, string[], string]> = {
  // SPEC-025 · eventos y calendario
  createEventRegistration: ["POST", `${S}/events/{event_id}/registrations`, U, "201"],
  listEventRegistrations: ["GET", `${S}/events/{event_id}/registrations`, OA, "200"],
  cancelEventRegistration: ["POST", `${S}/events/{event_id}/registrations/{registration_id}/cancel`, U, "200"],
  listMyEventRegistrations: ["GET", "/api/v1/me/event-registrations", U, "200"],
  getEventAttendance: ["GET", `${S}/events/{event_id}/attendance`, OA, "200"],
  joinWaitlist: ["POST", `${S}/waitlist`, U, "201"],
  listSpaceWaitlist: ["GET", `${S}/waitlist`, OA, "200"],
  listMyWaitlistEntries: ["GET", "/api/v1/me/waitlist", U, "200"],
  acceptWaitlistOffer: ["POST", `${S}/waitlist/{waitlist_entry_id}/accept`, U, "200"],
  leaveWaitlist: ["POST", `${S}/waitlist/{waitlist_entry_id}/leave`, U, "200"],
  createReservationSeries: ["POST", `${S}/reservation-series`, U, "201"],
  getReservationSeries: ["GET", `${S}/reservation-series/{series_id}`, U, "200"],
  cancelReservationSeries: ["POST", `${S}/reservation-series/{series_id}/cancel`, U, "200"],
  listMyReservationSeries: ["GET", "/api/v1/me/reservation-series", U, "200"],
  listRescheduleSuggestions: ["GET", `${S}/reservations/{reservation_id}/reschedule-suggestions`, U, "200"],
  exportMyReservationsIcs: ["GET", "/api/v1/me/reservations.ics", U, "200"],
  exportSpaceEventsIcs: ["GET", `${S}/events.ics`, U, "200"],
  getSpaceCalendar: ["GET", `${S}/calendar`, U, "200"],
  // SPEC-026 · comunicación
  listNewsletters: ["GET", `${S}/newsletters`, OA, "200"],
  createNewsletter: ["POST", `${S}/newsletters`, OA, "201"],
  getNewsletter: ["GET", `${S}/newsletters/{newsletter_id}`, OA, "200"],
  updateNewsletter: ["PATCH", `${S}/newsletters/{newsletter_id}`, OA, "200"],
  cancelNewsletter: ["POST", `${S}/newsletters/{newsletter_id}/cancel`, OA, "200"],
  listNewsletterIssues: ["GET", `${S}/newsletters/{newsletter_id}/issues`, OA, "200"],
  listSendApprovals: ["GET", "/api/v1/send-approvals", A, "200"],
  approveSend: ["POST", "/api/v1/send-approvals/{approval_id}/approve", A, "200"],
  rejectSend: ["POST", "/api/v1/send-approvals/{approval_id}/reject", A, "200"],
  listSpaceSurveys: ["GET", `${S}/surveys`, U, "200"],
  createSurvey: ["POST", `${S}/surveys`, OA, "201"],
  getSurvey: ["GET", `${S}/surveys/{survey_id}`, U, "200"],
  updateSurvey: ["PATCH", `${S}/surveys/{survey_id}`, OA, "200"],
  publishSurvey: ["POST", `${S}/surveys/{survey_id}/publish`, OA, "200"],
  closeSurvey: ["POST", `${S}/surveys/{survey_id}/close`, OA, "200"],
  submitSurveyResponse: ["POST", `${S}/surveys/{survey_id}/responses`, ["user"], "204"],
  getSurveyResults: ["GET", `${S}/surveys/{survey_id}/results`, OA, "200"],
  getMyTelegramLink: ["GET", "/api/v1/me/telegram-link", O, "200"],
  deleteMyTelegramLink: ["DELETE", "/api/v1/me/telegram-link", O, "204"],
  createTelegramLinkCode: ["POST", "/api/v1/me/telegram-link/code", O, "201"],
  // SPEC-027 · flota
  decommissionNode: ["POST", "/api/v1/nodes/{node_id}/decommission", A, "200"],
  getNodeCertificate: ["GET", "/api/v1/nodes/{node_id}/certificate", A, "200"],
  listNodeCertificates: ["GET", "/api/v1/nodes/{node_id}/certificates", A, "200"],
  rotateNodeCertificate: ["POST", "/api/v1/nodes/{node_id}/certificate/rotate", A, "202"],
  getCertificateRotation: ["GET", "/api/v1/nodes/{node_id}/certificate-rotations/{rotation_id}", A, "200"],
  listFleetCertificates: ["GET", "/api/v1/fleet/certificates", A, "200"],
  getAgentDeployment: ["GET", "/api/v1/agent-deployments/{agent_deployment_id}", A, "200"],
  promoteAgentDeployment: ["POST", "/api/v1/agent-deployments/{agent_deployment_id}/promote", A, "200"],
  abortAgentDeployment: ["POST", "/api/v1/agent-deployments/{agent_deployment_id}/abort", A, "200"],
  getFleetHealth: ["GET", "/api/v1/fleet/health", OA, "200"],
  setNodeMode: ["PUT", "/api/v1/nodes/{node_id}/mode", OA, "200"],
  setSpaceMode: ["PUT", `${S}/mode`, OA, "200"],
  listNodeModeProfiles: ["GET", "/api/v1/node-mode-profiles", OA, "200"],
  updateNodeModeProfile: ["PUT", "/api/v1/node-mode-profiles/{mode}", A, "200"],
  // SPEC-028 · análisis y asistente
  listSpaceAnomalies: ["GET", `${S}/anomalies`, OA, "200"],
  getSpaceForecast: ["GET", `${S}/forecast`, OA, "200"],
  getUviComparison: ["GET", `${S}/uvi-comparison`, OA, "200"],
  getModelComparison: ["GET", "/api/v1/validation/model-comparison", A, "200"],
  createAssistantDraft: ["POST", `${S}/assistant/drafts`, OA, "201"],
  listProposedActions: ["GET", "/api/v1/assistant/proposed-actions", U, "200"],
  getProposedAction: ["GET", "/api/v1/assistant/proposed-actions/{action_id}", U, "200"],
  confirmProposedAction: ["POST", "/api/v1/assistant/proposed-actions/{action_id}/confirm", U, "200"],
  rejectProposedAction: ["POST", "/api/v1/assistant/proposed-actions/{action_id}/reject", U, "200"],
  // SPEC-029 · tareas e incidencias
  getWorkItem: ["GET", WI, OA, "200"],
  listBoardWorkItems: ["GET", "/api/v1/work-items", OA, "200"],
  listWorkItemComments: ["GET", `${WI}/comments`, OA, "200"],
  createWorkItemComment: ["POST", `${WI}/comments`, OA, "201"],
  listWorkItemEvents: ["GET", `${WI}/events`, OA, "200"],
  listWorkItemChecks: ["GET", `${WI}/checks`, OA, "200"],
  createWorkItemCheck: ["POST", `${WI}/checks`, OA, "201"],
  updateWorkItemCheck: ["PATCH", `${WI}/checks/{check_id}`, OA, "200"],
  deleteWorkItemCheck: ["DELETE", `${WI}/checks/{check_id}`, OA, "204"],
  listAlertWorkItems: ["GET", `${S}/alerts/{alert_id}/work-items`, OA, "200"],
  createWorkItemFromAlert: ["POST", `${S}/alerts/{alert_id}/work-items`, OA, "201"],
  createIncident: ["POST", `${S}/incidents`, U, "201"],
  listSpaceIncidents: ["GET", `${S}/incidents`, OA, "200"],
  listMyIncidents: ["GET", "/api/v1/me/incidents", U, "200"],
  getIncident: ["GET", `${S}/incidents/{incident_id}`, U, "200"],
  updateIncident: ["PATCH", `${S}/incidents/{incident_id}`, OA, "200"],
  createWorkItemFromIncident: ["POST", `${S}/incidents/{incident_id}/work-items`, OA, "201"],
  // SPEC-030 · activos, plantillas, mantenimiento remoto y datos abiertos
  listSpaceAssets: ["GET", `${S}/assets`, OA, "200"],
  createAsset: ["POST", `${S}/assets`, OA, "201"],
  getAsset: ["GET", `${S}/assets/{asset_id}`, OA, "200"],
  updateAsset: ["PATCH", `${S}/assets/{asset_id}`, OA, "200"],
  listSpaceTemplates: ["GET", "/api/v1/space-templates", A, "200"],
  createSpaceTemplate: ["POST", "/api/v1/space-templates", A, "201"],
  getSpaceTemplate: ["GET", "/api/v1/space-templates/{template_id}", A, "200"],
  updateSpaceTemplate: ["PATCH", "/api/v1/space-templates/{template_id}", A, "200"],
  openMaintenanceSession: ["POST", "/api/v1/nodes/{node_id}/maintenance-sessions", A, "201"],
  listNodeMaintenanceSessions: ["GET", "/api/v1/nodes/{node_id}/maintenance-sessions", A, "200"],
  getMaintenanceSession: ["GET", "/api/v1/maintenance-sessions/{session_id}", A, "200"],
  closeMaintenanceSession: ["POST", "/api/v1/maintenance-sessions/{session_id}/close", A, "200"],
  runMaintenanceCommand: ["POST", "/api/v1/maintenance-sessions/{session_id}/commands", A, "202"],
  listMaintenanceCommands: ["GET", "/api/v1/maintenance-sessions/{session_id}/commands", A, "200"],
  listOpenDatasetsAdmin: ["GET", "/api/v1/open-data/datasets", A, "200"],
  createOpenDataset: ["POST", "/api/v1/open-data/datasets", A, "201"],
  getOpenDatasetAdmin: ["GET", "/api/v1/open-data/datasets/{dataset_id}", A, "200"],
  updateOpenDataset: ["PATCH", "/api/v1/open-data/datasets/{dataset_id}", A, "200"],
};

const api = dumpApi("spazia-api.openapi.yaml");

test("CP-01 F5 · spazia-api ≥ 1.16.0 con las 96 operaciones de las SPEC", () => {
  assert.ok(atLeast(api.version, [1, 16, 0]), `versión ${api.version}`);
  assert.equal(Object.keys(EXPECTED).length, 96);
});

test("CP-01 F5 · cada operación de las SPEC existe con su método, ruta, roles, éxito y errores 400/401/403/404/429", () => {
  const bad: string[] = [];
  for (const [id, [method, path, roles, ok]] of Object.entries(EXPECTED)) {
    const op = api.ops[id];
    if (!op) { bad.push(`${id}: ausente`); continue; }
    if (op.method !== method || op.path !== path) bad.push(`${id}: ${op.method} ${op.path}`);
    if (JSON.stringify([...(op.roles ?? [])].sort()) !== JSON.stringify([...roles].sort())) bad.push(`${id}: roles ${op.roles}`);
    if (!op.responses[ok]) bad.push(`${id}: sin ${ok}`);
    for (const c of ["400", "401", "403", "404", "429"]) if (!op.responses[c]) bad.push(`${id}: sin ${c}`);
    if (!op.scope) bad.push(`${id}: sin ámbito de datos`);
  }
  assert.deepEqual(bad, []);
});

test("CP-01 F5 · retiro, rotación de certificado y promoción de despliegue exigen segundo factor (TotpRequired)", () => {
  for (const id of ["decommissionNode", "rotateNodeCertificate", "promoteAgentDeployment"]) {
    assert.equal(api.ops[id].sensitive, true, `${id} no es sensible`);
  }
});

test("CP-01 F5 · códigos específicos: conflicto en la orden de mantenimiento, 415 en incidencias, 422 en la comparación", () => {
  const rm = api.ops.runMaintenanceCommand.responses;
  assert.ok(rm["409"] && rm["422"], "la orden de mantenimiento distingue conflicto y orden no permitida");
  const ci = api.ops.createIncident;
  assert.deepEqual(ci.body_types, ["application/json"], "la incidencia no admite adjuntos");
  assert.ok(ci.responses["415"], "falta 415 en createIncident");
  assert.ok(api.ops.getModelComparison.responses["422"], "falta 422 en getModelComparison");
  assert.notEqual(api.ops.cancelReservation?.body_required, true, "el motivo de cancelación es opcional para el propio usuario");
});

test("CP-01 F5 · la encuesta anónima no guarda identidad; el enlace de Telegram y el certificado no exponen secretos", () => {
  const s = oasSchemas("spazia-api.openapi.yaml", ["SurveyResponseSubmit", "TelegramLink", "NodeCertificate", "SurveyResults"]);
  const text = (x: unknown) => JSON.stringify(Object.keys((x as any)?.properties ?? {}));
  const names = (x: any): string[] => (x && typeof x === "object")
    ? Object.entries(x).flatMap(([k, v]) => (k === "properties" ? [...Object.keys(v as object), ...names(v)] : names(v))) : [];
  for (const n of names(s.SurveyResponseSubmit)) assert.doesNotMatch(n, /user|email|^ip|_at$|device|session|name/i, `campo ${n}`);
  assert.equal(s.SurveyResponseSubmit.additionalProperties, false);
  assert.doesNotMatch(text(s.TelegramLink), /chat|token|phone|username/i);
  assert.doesNotMatch(text(s.NodeCertificate), /key|pem|private|secret/i);
  assert.match(JSON.stringify(s.SurveyResults), /suppressed/);
});

test("CP-01 F5 · el pronóstico se rotula «Referencial, no confiable» (FE-77)", () => {
  const [errs] = [oasErrors("spazia-api.openapi.yaml", [
    { schema: "Forecast", doc: { space_id: "0193a5d3-0000-7000-a000-000000000001", date: "2026-12-01", available: false, label: "Referencial, no confiable", days_with_data: 3, weekday_samples: 0, reason: "insufficient_history", points: [] } },
    { schema: "Forecast", doc: { space_id: "0193a5d3-0000-7000-a000-000000000001", date: "2026-12-01", available: false, label: "Referencial", days_with_data: 3, weekday_samples: 0, reason: "insufficient_history", points: [] } },
  ])];
  assert.deepEqual(errs[0], [], "el rótulo completo debe validar");
  assert.ok(errs[1].length > 0, "un rótulo distinto debe rechazarse");
  const f = oasSchemas("spazia-api.openapi.yaml", ["Forecast"]).Forecast;
  assert.deepEqual(Object.keys(f.properties.label).filter((k) => k !== "description").sort(), ["const"], "el rótulo solo declara su valor fijo");
});

test("CP-01 F5 · despliegue escalonado con umbral de aborto fijo del 10 %", () => {
  const d = oasSchemas("spazia-api.openapi.yaml", ["AgentDeployment"]).AgentDeployment;
  assert.equal(d.properties.abort_threshold_pct.const, 10);
});

test("CP-01 F5 · la orden de mantenimiento solo admite la lista cerrada y sus parámetros acotados", () => {
  const sid = (type: string, params?: object) => ({ schema: "MaintenanceCommandRequest", doc: params === undefined ? { type } : { type, params } });
  const cases = [
    sid("diag_system_status"),
    sid("diag_tail_logs", { service: "agent", lines: 100, level: "error" }),
    sid("flush_queue"),
    sid("update_config", {}),
    sid("shell", { command: "ls" }),
    sid("diag_tail_logs", { service: "agent", lines: 101, level: "error" }),
    sid("diag_tail_logs", { service: "agent", lines: 10, level: "error", path: "/var/log" }),
    sid("diag_system_status", { command: "uptime" }),
    sid("diag_service_status", { service: "sshd" }),
  ];
  const errs = oasErrors("spazia-api.openapi.yaml", cases);
  for (let i = 0; i < 3; i++) assert.deepEqual(errs[i], [], `caso válido ${i}`);
  for (let i = 3; i < cases.length; i++) assert.ok(errs[i].length > 0, `caso inválido ${i} aceptado: ${JSON.stringify(cases[i].doc)}`);
});

test("CP-01 F5 · cancelación con motivo de 1 a 200 caracteres; acciones propuestas con tipos y estados cerrados", () => {
  const errs = oasErrors("spazia-api.openapi.yaml", [
    { schema: "ReservationCancelRequest", doc: { reason: "Lluvia" } },
    { schema: "ReservationCancelRequest", doc: { reason: "" } },
    { schema: "ReservationCancelRequest", doc: { reason: "x".repeat(201) } },
  ]);
  assert.deepEqual(errs[0], []);
  assert.ok(errs[1].length > 0 && errs[2].length > 0);
  const p = oasSchemas("spazia-api.openapi.yaml", ["ProposedAction"]).ProposedAction;
  assert.deepEqual([...p.properties.status.enum].sort(), ["confirmed", "expired", "failed", "pending", "rejected"]);
  assert.ok(p.properties.kind.enum.includes("reservation_cancel") && p.properties.kind.enum.includes("space_closure"));
});

test("CP-01 F5 · conjunto de datos abiertos: k mínimo ≥ 5, granularidad hora o día y licencia CC-BY-4.0", () => {
  const base = { slug: "aire-parque", title: "Aire del parque", kind: "environment", granularity: "hour", space_ids: ["0193a5d3-0000-7000-a000-000000000001"], from: "2026-12-01" };
  const errs = oasErrors("spazia-api.openapi.yaml", [
    { schema: "OpenDatasetAdmin", doc: base },
    { schema: "OpenDatasetAdmin", doc: { ...base, k_min: 3 } },
    { schema: "OpenDatasetAdmin", doc: { ...base, granularity: "15min" } },
    { schema: "OpenDatasetAdmin", doc: { ...base, license: "propietaria" } },
  ]);
  assert.deepEqual(errs[0], []);
  for (let i = 1; i < 4; i++) assert.ok(errs[i].length > 0, `caso ${i} aceptado`);
});

test("CP-01 F5 · los interruptores incluyen Telegram y la fachada SensorThings", () => {
  const fs = oasSchemas("spazia-api.openapi.yaml", ["FeatureSwitch"]).FeatureSwitch;
  for (const k of ["telegram", "sensorthings_facade"]) assert.ok(fs.properties.switch_key.enum.includes(k), k);
});

const pub = dumpApi("public-api.openapi.yaml");

test("CP-01 F5 · datos abiertos públicos: tres GET sin clave, con caché, CSV en filas y errores declarados", () => {
  const ids = ["listOpenDatasets", "getOpenDataset", "getOpenDatasetRows"];
  for (const id of ids) {
    const op = pub.ops[id];
    assert.ok(op, `${id} ausente`);
    assert.equal(op.method, "GET");
    assert.match(op.path, /^\/api\/public\/v1\/open-data\/datasets/);
    assert.deepEqual(op.security, [], `${id} debe ser público (sin clave)`);
    assert.ok(op.headers["200"].includes("Cache-Control"), `${id} sin Cache-Control`);
    for (const c of ["400", "404", "429"]) assert.ok(op.responses[c], `${id} sin ${c}`);
  }
  assert.ok(pub.ops.getOpenDatasetRows.content["200"].includes("text/csv"));
  assert.ok(pub.ops.getOpenDatasetRows.responses["406"]);
  for (const p of Object.keys(pub.methods).filter((p) => p.includes("open-data"))) assert.deepEqual(pub.methods[p], ["get"]);
});

test("CP-01 F5 · una celda suprimida lleva nulos y nunca 0; una fila no expone identificadores internos", () => {
  const row = { period_start: "2026-12-01T10:00:00Z", space: "Parque Central", variable: "occupancy", value: 4, min: 2, max: 6, n: 60, suppressed: false };
  const errs = oasErrors("public-api.openapi.yaml", [
    { schema: "OpenDatasetRow", doc: row },
    { schema: "OpenDatasetRow", doc: { ...row, value: null, min: null, max: null, n: null, suppressed: true } },
    { schema: "OpenDatasetRow", doc: { ...row, value: 0, min: null, max: null, n: null, suppressed: true } },
    { schema: "OpenDatasetRow", doc: { ...row, value: null, min: null, max: null, n: 0, suppressed: true } },
    { schema: "OpenDatasetRow", doc: (({ suppressed, ...r }) => r)(row) },
    { schema: "OpenDatasetRow", doc: { ...row, node_id: "0193a5d3-0000-7000-a000-000000000001" } },
    { schema: "OpenDatasetRow", doc: { ...row, value: 0, min: 0, max: 0, n: 60 } },
  ]);
  assert.deepEqual(errs[0], [], "fila publicada");
  assert.deepEqual(errs[1], [], "fila suprimida con nulos");
  assert.ok(errs[2].length > 0, "suprimida con valor 0 aceptada");
  assert.ok(errs[3].length > 0, "suprimida con n=0 aceptada");
  assert.ok(errs[4].length > 0, "fila sin marca de supresión aceptada");
  assert.ok(errs[5].length > 0, "fila con identificador interno aceptada");
  assert.deepEqual(errs[6], [], "un 0 medido sí se publica");
});

const st = dumpApi("sensorthings.openapi.yaml");
const ST = "/sensorthings/v1.1"; // ADR-0026: un Thing es un espacio.
const STA = "/api/sta/v1.1"; // ADR-0031: un Thing es un nodo; además declara el documento raíz.

test("CP-01 F5 · SensorThings 1.1: catorce recursos en cada base y raíz en /api/sta, solo GET, con 404 y 405, sin cuerpo y con clave de cliente", () => {
  const resources = [
    "Datastreams", "Datastreams({id})", "Datastreams({id})/Observations", "Locations", "Locations({id})",
    "ObservedProperties", "ObservedProperties({id})", "Observations({id})", "Sensors", "Sensors({id})",
    "Things", "Things({id})", "Things({id})/Datastreams", "Things({id})/Locations",
  ];
  const paths = [...resources.map((p) => `${ST}/${p}`), STA, ...resources.map((p) => `${STA}/${p}`)];
  assert.deepEqual(Object.keys(st.methods).sort(), paths.sort());
  // Una operación propia por ruta: así las reglas por operación alcanzan a todas.
  assert.deepEqual(Object.values(st.ops).map((op) => op.path).sort(), paths);
  for (const [p, m] of Object.entries(st.methods)) assert.deepEqual(m, ["get"], `${p} admite ${m}`);
  for (const [id, op] of Object.entries(st.ops)) {
    for (const c of ["200", "404", "405", "429"]) assert.ok(op.responses[c], `${id} sin ${c}`);
    assert.deepEqual(op.body_types, [], `${id} declara cuerpo`);
    assert.notDeepEqual(op.security, [], `${id} no puede ser anónima`);
  }
  assert.ok(JSON.stringify(st.security).includes("apiKey"), "falta la clave de cliente global");
});
