// Tarjeta de acción propuesta (CP-31, FE-203, FE-204): sin identificadores ni códigos, «Confirmar» sin foco previo y
// solo llama a `confirm` con el identificador de la propuesta; lo que afecta a terceros pide un segundo paso.
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { registerMessages, t } from "../../../i18n";
import { assistantMessages } from "../../../i18n/es/assistant";
import { withPrefs } from "../../../lib/prefsForTest";
import type { ProposedAction } from "./api";
import { statusOf, whenLabel } from "./model";
import { ProposalCard } from "./ProposalCard";

registerMessages(assistantMessages);

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

const ID = "0f0e0d0c-1111-4222-8333-444455556666";
const SPACE = "00000000-0000-4000-8000-0000000000a1";

const action = (change: Partial<ProposedAction> = {}, second = false): ProposedAction => ({
  action_id: ID,
  kind: "reservation_create",
  status: "pending",
  space: { space_id: SPACE, name: "Cancha Norte" },
  summary: {
    verb: "Reservar",
    title: "Reserva de la cancha",
    when: { starts_at: "2026-12-05T21:00:00Z", ends_at: "2026-12-05T22:00:00Z" },
    people: 8,
    reason: "Partido del barrio",
    consequences: ["El horario quedará a tu nombre."],
    second_step: second,
  },
  created_at: new Date().toISOString(),
  expires_at: new Date(Date.now() + 9 * 60_000 + 30_000).toISOString(),
  decided_at: null,
  failure_code: null,
  failure_message: null,
  result: null,
  ...change,
});

let box: HTMLDivElement;
let root: Root;
const calls: { url: string; method: string; body: unknown }[] = [];

beforeEach(() => {
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  box = document.createElement("div");
  document.body.append(box);
  root = createRoot(box);
  calls.length = 0;
  vi.stubGlobal("fetch", (url: string, init: RequestInit = {}) => {
    calls.push({ url, method: init.method ?? "GET", body: init.body });
    const outcome = { action: action({ status: "confirmed" }), message: "Reserva creada." };
    return Promise.resolve(new Response(JSON.stringify(outcome), { status: 200 }));
  });
});

afterEach(() => {
  act(() => root.unmount());
  box.remove();
  vi.unstubAllGlobals();
});

function render(value: ProposedAction) {
  act(() =>
    root.render(
      <QueryClientProvider client={new QueryClient()}>
        <ProposalCard action={value} />
      </QueryClientProvider>,
    ),
  );
}

const button = (name: string) =>
  [...document.querySelectorAll("button")].find((b) => b.textContent?.trim() === name) as HTMLButtonElement;
const click = (name: string) => act(async () => button(name).click());

describe("tarjeta de acción propuesta", () => {
  it("muestra los datos en lenguaje de persona, sin identificadores ni códigos y sin foco en «Confirmar»", () => {
    render(action());
    const text = box.textContent ?? "";
    for (const piece of ["Reservar", "Cancha Norte", "16:00 a 17:00", "8", "Partido del barrio", "Vence en 9 min"])
      expect(text).toContain(piece);
    expect(box.innerHTML).not.toContain(ID);
    expect(box.innerHTML).not.toContain(SPACE);
    expect(text).not.toMatch(/reservation_create|pending|[a-z]+_[a-z]+/);
    expect(document.activeElement).toBe(document.body);
    expect(box.querySelector('[aria-live="polite"]')).not.toBeNull();
  });

  it("«Confirmar» solo llama a confirm con la propuesta y sin cuerpo, y anuncia el resultado", async () => {
    render(action());
    await click(t("assistant.action.confirm"));
    await act(() => vi.waitFor(() => expect(box.textContent).toContain("Reserva creada.")));
    expect(calls).toEqual([
      { url: `/api/v1/assistant/proposed-actions/${ID}/confirm`, method: "POST", body: undefined },
    ]);
  });

  it("lo que afecta a terceros pide un segundo paso antes de enviar", async () => {
    render(action({ kind: "space_closure" }, true));
    await click(t("assistant.action.confirm"));
    expect(calls).toEqual([]);
    expect(document.querySelector('[role="alertdialog"]')).not.toBeNull();
    expect(document.activeElement?.textContent).toBe(t("assistant.action.secondCancel"));
    await click(t("assistant.action.secondOk"));
    expect(calls.map((c) => c.url)).toEqual([`/api/v1/assistant/proposed-actions/${ID}/confirm`]);
  });

  it("el tope diario de confirmaciones se explica y no se confunde con el límite de ritmo (R19)", async () => {
    vi.stubGlobal("fetch", (_url: string, init: RequestInit = {}) =>
      Promise.resolve(
        init.method === "POST"
          ? new Response(JSON.stringify({ status: 429, code: "proposal_quota" }), { status: 429 })
          : new Response(JSON.stringify(action()), { status: 200 }),
      ),
    );
    render(action());
    await click(t("assistant.action.confirm"));
    await act(() => vi.waitFor(() => expect(box.textContent).toContain(t("assistant.action.error.quota"))));
    expect(box.textContent).not.toContain("proposal_quota");
  });

  it("vencida no ofrece confirmar", () => {
    const old = action({ expires_at: new Date(Date.now() - 1000).toISOString() });
    expect(statusOf(old, Date.now())).toBe("expired");
    render(old);
    expect(button(t("assistant.action.confirm"))).toBeUndefined();
    expect(box.textContent).toContain(t("assistant.action.expiredHint"));
  });

  it("la fecha sale en la hora del espacio y nombra los dos días si cambia", () => {
    withPrefs({ dateFormat: "long" });
    const label = whenLabel({ starts_at: "2026-12-05T21:00:00Z", ends_at: "2026-12-07T22:00:00Z" });
    expect(label).toContain("16:00");
    expect(label).toContain("17:00");
    expect(label).toMatch(/5 de diciembre.*7 de diciembre/);
    withPrefs();
  });
});
