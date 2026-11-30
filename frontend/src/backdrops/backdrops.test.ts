// Registro de los fondos (FE-206): cubre el contrato, se retira sin romper lo guardado y respeta la quietud.
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";
import type { BackdropId } from "../theme/prefs";
import { phaseOf } from "./daylight";

const CONTRATO: Record<BackdropId, true> = {
  none: true,
  subtle: true,
  nodes: true,
  contours: true,
  halos: true,
  daylight: true,
};

beforeAll(() => {
  vi.stubGlobal("matchMedia", () => ({ matches: false, addEventListener() {}, removeEventListener() {} }));
  vi.stubGlobal(
    "ResizeObserver",
    class {
      observe() {}
      disconnect() {}
    },
  );
});
afterAll(() => vi.unstubAllGlobals());

describe("fondos opcionales", () => {
  it("sin el registro, un fondo guardado cae a «none»", async () => {
    vi.resetModules();
    const { parsePrefs } = await import("../theme/prefs");
    expect(parsePrefs({ backdrop: "nodes" }).backdrop).toBe("none");
    expect(parsePrefs({ backdrop: "subtle" }).backdrop).toBe("subtle");
  });

  it("con el registro ofrece los mismos valores que el contrato", async () => {
    vi.resetModules();
    await import("./index");
    const { backdropIds, parsePrefs } = await import("../theme/prefs");
    expect([...backdropIds()].sort()).toEqual(Object.keys(CONTRATO).sort());
    expect(parsePrefs({ backdrop: "nodes" }).backdrop).toBe("nodes");
  });

  it("monta la capa al activar, la detiene sin movimiento o con la pestaña oculta y la retira", async () => {
    vi.resetModules();
    await import("./index");
    const { initPrefs, setPref } = await import("../theme/store");
    initPrefs();
    expect(document.querySelector(".sp-backdrop")).toBeNull();

    setPref("backdrop", "halos");
    const capa = () => document.querySelector<HTMLElement>(".sp-backdrop");
    expect(capa()?.getAttribute("aria-hidden")).toBe("true");
    await vi.waitFor(() => expect(capa()?.hasAttribute("data-running")).toBe(true));

    setPref("motion", "reduced");
    await vi.waitFor(() => expect(capa()?.hasAttribute("data-running")).toBe(false));
    setPref("motion", "functional");
    await vi.waitFor(() => expect(capa()?.hasAttribute("data-running")).toBe(true));

    Object.defineProperty(document, "hidden", { configurable: true, get: () => true });
    document.dispatchEvent(new Event("visibilitychange"));
    expect(capa()?.hasAttribute("data-running")).toBe(false);
    Reflect.deleteProperty(document, "hidden");

    setPref("backdrop", "none");
    expect(capa()).toBeNull();
    expect(document.documentElement.hasAttribute("data-backdrop-live")).toBe(false);
  });

  it("si se cambia antes de que llegue el dibujo, solo queda el último", async () => {
    vi.resetModules();
    await import("./index");
    const { initPrefs, setPref } = await import("../theme/store");
    initPrefs();
    setPref("backdrop", "halos");
    setPref("backdrop", "daylight");
    await vi.waitFor(() => expect(document.querySelector(".sp-daylight[data-running]")).not.toBeNull());
    expect(document.querySelectorAll(".sp-backdrop")).toHaveLength(1);
    expect(document.querySelector(".sp-halos")).toBeNull();
    setPref("backdrop", "none");
  });

  it("el ciclo del día sigue la hora local", () => {
    expect([4.9, 5, 8, 17, 19.5].map(phaseOf)).toEqual(["night", "dawn", "day", "dusk", "night"]);
  });
});
