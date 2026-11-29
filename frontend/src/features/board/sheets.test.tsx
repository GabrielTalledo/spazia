// Las fichas de tarea e incidencia hablan en español y con nombres: ni identificadores ni códigos (SPEC-029 R15).
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { registerMessages, t } from "../../i18n";
import { boardMessages } from "../../i18n/es/board";
import { IncidentDetail } from "../incidents/IncidentDetail";
import { TaskSheet } from "./TaskSheet";

registerMessages(boardMessages);

vi.mock("../../app/useSession", () => ({
  useMe: () => ({ user_id: "00000000-0000-4000-8000-000000000001", display_name: "Ana Quispe", role: "operator" }),
}));

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

const ID = (n: number) => `00000000-0000-4000-8000-00000000000${n}`;
const person = { app_user_id: ID(2), display_name: "Luis Rojas" };
const task = {
  work_item_id: ID(3),
  title: "Ajustar el aro",
  status: "in_progress",
  priority: "high",
  assignee: person,
  assignee_id: ID(2),
  origin: "incident",
  alert: null,
  incident: { incident_id: ID(4), category: "equipment", status: "in_progress" },
  checks_total: 1,
  checks_done: 0,
};
const incident = {
  incident_id: ID(4),
  space_id: ID(5),
  category: "equipment",
  description: "El aro de la zona norte está suelto.",
  status: "in_progress",
  created_at: "2026-03-01T15:00:00Z",
  updated_at: "2026-03-01T15:00:00Z",
  reporter: { display_name: "Rosa Díaz" },
  work_item: { work_item_id: ID(3), title: "Ajustar el aro", status: "in_progress" },
};

function answer(url: string): unknown {
  if (url.includes("/checks")) return [{ check_id: ID(6), label: "Revisar pernos", done: false, position: 1 }];
  if (url.includes("/incidents/")) return incident;
  return task;
}

let host: HTMLDivElement;
let root: Root;

beforeEach(() => {
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  vi.stubGlobal("fetch", (url: string) =>
    Promise.resolve(
      new Response(JSON.stringify(answer(String(url))), { headers: { "Content-Type": "application/json" } }),
    ),
  );
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  document.body.innerHTML = "";
  vi.unstubAllGlobals();
});

async function show(node: ReactNode, expected: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  act(() =>
    root.render(
      <QueryClientProvider client={client}>
        <MemoryRouter>{node}</MemoryRouter>
      </QueryClientProvider>,
    ),
  );
  await vi.waitFor(() => expect(document.body.textContent).toContain(expected));
  return document.body.textContent ?? "";
}

const FORBIDDEN = /[0-9a-f]{8}-[0-9a-f]{4}|in_progress|work_item|equipment|operator/i;

describe("fichas sin identificadores", () => {
  it("la tarea muestra estado, responsable, origen y lista en palabras", async () => {
    const noop = () => {};
    const text = await show(
      <TaskSheet spaceId={ID(5)} spaceSlug="cancha-norte" itemId={ID(3)} seen={[]} onClose={noop} />,
      "Revisar pernos",
    );
    expect(text).toContain(t("board.status.inProgress"));
    expect(text).toContain("Luis Rojas");
    expect(text).toContain(t("board.detail.incident", { category: t("incident.category.equipment") }));
    expect(text).not.toMatch(FORBIDDEN);
  });

  it("la incidencia muestra quién reportó, su estado y la tarea enlazada", async () => {
    const text = await show(
      <IncidentDetail spaceId={ID(5)} spaceSlug="cancha-norte" incidentId={ID(4)} onClose={() => {}} />,
      "Rosa Díaz",
    );
    expect(text).toContain(t("incident.status.inProgress"));
    expect(text).toContain("Ajustar el aro");
    expect(text).not.toMatch(FORBIDDEN);
  });
});
