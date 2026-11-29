// Reglas de boletines y aprobaciones (FE-31, FE-34).
import { describe, expect, it } from "vitest";
import { registerMessages } from "../../i18n";
import { newsletterMessages } from "./messagesF5";
import {
  hoursLeft,
  isQuiet,
  newsletterBody,
  newsletterDraft,
  scheduleOf,
  scheduleText,
  validateNewsletter,
} from "./newsletterModel";

registerMessages(newsletterMessages);

const draft = { ...newsletterDraft(null), title: " Novedades ", body: "Texto" };

describe("boletines", () => {
  it("pide asunto, mensaje, hora y un rango válido", () => {
    expect(validateNewsletter(draft)).toEqual({});
    const bad = { ...draft, title: " ", body: "x".repeat(4001), time: "", audience: "reservation_range" as const };
    expect(Object.keys(validateNewsletter(bad)).sort()).toEqual(["body", "range", "time", "title"]);
  });

  it("envía solo el día que corresponde a la frecuencia", () => {
    expect(scheduleOf(draft)).toEqual({ frequency: "weekly", weekday: 1, time: "09:00" });
    expect(scheduleOf({ ...draft, frequency: "monthly", monthDay: 15 })).toEqual({
      frequency: "monthly",
      day_of_month: 15,
      time: "09:00",
    });
    expect(newsletterBody(draft)).toMatchObject({ title: "Novedades", audience: { kind: "space_users" } });
  });

  it("describe la programación en palabras y detecta el silencio nocturno", () => {
    expect(scheduleText({ frequency: "weekly", weekday: 3, time: "08:30" })).toBe("cada miércoles a las 08:30");
    expect(scheduleText({ frequency: "monthly", day_of_month: 2, time: "10:00" })).toBe(
      "el día 2 de cada mes a las 10:00",
    );
    expect(["06:59", "22:00", "07:00", "21:59"].map(isQuiet)).toEqual([true, true, false, false]);
  });

  it("cuenta las horas que quedan de las 72 de una solicitud", () => {
    const requested = "2026-11-29T10:00:00Z";
    expect(hoursLeft(requested, Date.parse("2026-11-29T12:30:00Z"))).toBe(69);
    expect(hoursLeft(requested, Date.parse("2026-12-05T00:00:00Z"))).toBe(0);
  });
});
