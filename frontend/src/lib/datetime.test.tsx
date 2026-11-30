// Formateador único (FE-95): 12 horas y fecha larga cambian la salida, también en las vistas y sin recargar.
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import type { OccupancySeries } from "../api/endpoints";
import { registerMessages } from "../i18n";
import { assistantMessages } from "../i18n/es/assistant";
import { newsletterMessages } from "../features/comms/messagesF5";
import { tasksMessages } from "../features/tasks/messages";
import { formatDay as assetDay } from "../features/assets/model";
import { whenLabel } from "../features/assistant/proposals/model";
import { scheduleText } from "../features/comms/newsletterModel";
import { showIntervals } from "../features/spaces/hours";
import { formatLima } from "../features/tasks/format";
import { describeSchedule } from "../features/tasks/model";
import { DayStrip } from "../routes/panel/DayStrip";
import {
  formatAxisDate,
  formatClock,
  formatDate,
  formatDayMonth,
  formatMonthTag,
  localizeTimes,
  useDateTimeFormat,
} from "./datetime";
import { withPrefs } from "./prefsForTest";

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

registerMessages(assistantMessages);
registerMessages(tasksMessages);
registerMessages(newsletterMessages);

const INSTANT = "2026-10-12T21:33:00Z";
const LIMA = { tz: "America/Lima" };
const plain = (text: string) => text.replace(/\s/g, " ");
const largo = () => withPrefs({ hourFormat: "12h", dateFormat: "long" });

beforeEach(() => withPrefs());
afterEach(() => withPrefs());

describe("formateador único de fecha y hora", () => {
  it("por omisión escribe fecha numérica de dos cifras y 24 horas", () => {
    expect(formatDate("2026-10-12")).toBe("12/10/2026");
    expect(formatDayMonth("2026-11-05")).toBe("05/11");
    expect(formatAxisDate("2026-11-05")).toBe("05/11");
    expect(plain(formatClock(INSTANT, LIMA))).toBe("16:33");
  });

  it("con 12 horas y fecha larga cambia la salida y no abrevia el mes", () => {
    largo();
    expect(formatDate("2026-10-12")).toBe("12 de octubre de 2026");
    expect(formatDayMonth("2026-10-12")).toBe("12 de octubre");
    expect(formatMonthTag("2026-10-12")).toMatch(/^octubre$/i);
    expect(plain(formatClock(INSTANT, LIMA))).toBe("4:33 p. m.");
    expect(plain(localizeTimes("Silencio de 22:00 a 07:00"))).toBe("Silencio de 10:00 p. m. a 7:00 a. m.");
  });

  it("las vistas que fijaban su formato siguen ahora las dos preferencias", () => {
    const salidas = () =>
      [
        formatLima(INSTANT, undefined, Date.parse(INSTANT)),
        assetDay("2026-10-12"),
        whenLabel({ starts_at: INSTANT, ends_at: "2026-10-12T22:00:00Z" }),
        describeSchedule({ cron_expr: "0 18 * * 1", run_at: null }),
        scheduleText({ frequency: "weekly", weekday: 1, time: "18:00" }),
        showIntervals([["13:00", "18:00"]]),
      ].map(plain);
    const antes = salidas();
    antes.forEach((texto) => expect(texto).not.toMatch(/[ap]\. m\./));
    largo();
    const despues = salidas();
    despues.forEach((texto, i) => expect(texto).not.toBe(antes[i]));
    expect(despues[0]).toBe("12 de octubre, 4:33 p. m.");
    expect(despues[1]).toBe("12 de octubre de 2026");
    expect(despues[2]).toContain("12 de octubre");
    despues
      .filter((_, i) => i !== 1)
      .forEach((texto) => {
        expect(texto).toMatch(/p\. m\./);
        expect(texto).not.toMatch(/\b(1[3-9]|2[0-3]):\d\d/);
      });
  });

  it("una vista montada se repinta al cambiar la preferencia, sin recargar", () => {
    globalThis.IS_REACT_ACT_ENVIRONMENT = true;
    const occupancy = { points: [] } as unknown as OccupancySeries;
    function Vista() {
      useDateTimeFormat();
      return <DayStrip occupancy={occupancy} low={5} high={10} now={Date.parse(INSTANT)} />;
    }
    const box = document.createElement("div");
    const root = createRoot(box);
    act(() => root.render(<Vista />));
    expect(plain(box.textContent ?? "")).toContain("18 h");
    expect(plain(box.textContent ?? "")).not.toMatch(/[ap]\. ?m\./);
    act(() => largo());
    expect(plain(box.textContent ?? "")).toContain("6 p. m.");
    expect(plain(box.textContent ?? "")).not.toContain("18 h");
    act(() => root.unmount());
  });
});
