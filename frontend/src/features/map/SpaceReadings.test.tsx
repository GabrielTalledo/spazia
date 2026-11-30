// Lecturas del espacio en el mapa (CAMBIO-016): valor, unidad y edad por variable, «Sin dato» si falta y enlace al panel del espacio.
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { keys } from "../../api/queries";
import { registerMessages, t } from "../../i18n";
import { mapMessages } from "./messages";
import { SpaceReadings } from "./SpaceReadings";

registerMessages(mapMessages);

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

const ID = "00000000-0000-4000-8000-000000000005";
const hace = (s: number) => new Date(Date.now() - s * 1000).toISOString();

let host: HTMLDivElement;
let root: Root;

beforeEach(() => {
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  document.body.innerHTML = "";
});

function show(count: number | null) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  client.setQueryData(keys.variables(ID), [
    { code: "temp_c", unit: "°C", enabled: true, precision: 1 },
    { code: "rh", unit: "%", enabled: true, precision: 0 },
    { code: "uv_index", unit: "UV", enabled: false },
  ]);
  client.setQueryData(keys.current(ID), {
    space_id: ID,
    version: 1,
    variables: [
      { code: "temp_c", value: 23.8, ts: hace(180), age_s: 180 },
      { code: "rh", value: null, ts: hace(7200), age_s: 7200, stale: true },
    ],
    occupancy: { count, level: count === null ? null : "medium", ts: count === null ? null : hace(60) },
  });
  act(() =>
    root.render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <SpaceReadings spaceId={ID} slug="cancha-norte" name="Cancha Norte" />
        </MemoryRouter>
      </QueryClientProvider>,
    ),
  );
  return host;
}

describe("SpaceReadings", () => {
  it("muestra cada variable habilitada con valor, unidad y edad", () => {
    const el = show(30);
    const items = [...el.querySelectorAll("li")].map((li) => li.textContent ?? "");
    expect(items).toHaveLength(3);
    expect(items[0]).toContain(t("map.layer.occupancy"));
    expect(items[0]).toContain(t("map.readings.occupancy", { n: 30 }));
    expect(items[1]).toMatch(/23[.,]8 °C/);
    expect(items[1]).toMatch(/hace 3 min/);
    expect(el.textContent).not.toContain("UV");
  });

  it("sin lectura vigente dice «Sin dato», nunca un valor vencido", () => {
    const el = show(null);
    const items = [...el.querySelectorAll("li")].map((li) => li.textContent ?? "");
    expect(items[0]).toContain(t("panel.noData"));
    expect(items[2]).toContain(t("panel.noData"));
    expect(items[2]).not.toMatch(/\d+ %/);
  });

  it("lleva al panel del espacio sin mostrar identificadores", () => {
    const el = show(30);
    const enlace = el.querySelector("a");
    expect(enlace?.getAttribute("href")).toBe("/panel?space=cancha-norte");
    expect(enlace?.textContent).toContain(t("map.readings.details"));
    expect(el.textContent).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}|temp_c|uv_index/);
  });
});
