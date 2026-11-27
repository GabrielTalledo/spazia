// Pruebas del modelo de tareas programadas: frecuencia ⇄ expresión del contrato, frases legibles y validación.
import { beforeAll, describe, expect, it } from "vitest";
import { registerMessages } from "../../i18n";
import { tasksMessages } from "./messages";
import {
  DEFAULT_SCHEDULE,
  ADMIN_KINDS,
  OPERATOR_KINDS,
  describeSchedule,
  fromCron,
  kindsFor,
  needsSpace,
  paramsOf,
  scheduleOf,
  toCadence,
  validateTask,
  type TaskForm,
} from "./model";

beforeAll(() => registerMessages(tasksMessages));

const form = (c: Partial<TaskForm> = {}): TaskForm => ({
  kind: "report",
  title: "Informe semanal",
  spaceId: "e1",
  schedule: { ...DEFAULT_SCHEDULE },
  keepCadence: false,
  enabled: true,
  report: { period: "weekly", format: "pdf" },
  noticeId: "",
  ...c,
});

describe("programación", () => {
  it("arma la expresión diaria, semanal y mensual en hora de Lima", () => {
    expect(toCadence({ ...DEFAULT_SCHEDULE, freq: "daily", time: "07:30" })).toEqual({
      cron_expr: "30 7 * * *",
      run_at: null,
    });
    expect(toCadence({ ...DEFAULT_SCHEDULE, freq: "weekly", weekday: 1, time: "08:00" }).cron_expr).toBe("0 8 * * 1");
    expect(toCadence({ ...DEFAULT_SCHEDULE, freq: "monthly", monthday: 5, time: "06:15" }).cron_expr).toBe(
      "15 6 5 * *",
    );
  });
  it("la fecha fija lleva el desfase de Lima y ninguna expresión periódica", () => {
    expect(toCadence({ ...DEFAULT_SCHEDULE, freq: "once", date: "2026-12-01", time: "08:00" })).toEqual({
      cron_expr: null,
      run_at: "2026-12-01T08:00:00-05:00",
    });
  });
  it("lee de vuelta las expresiones sencillas y marca como a medida las demás", () => {
    expect(fromCron("30 7 * * *")).toMatchObject({ freq: "daily", time: "07:30" });
    expect(fromCron("0 8 * * 1")).toMatchObject({ freq: "weekly", weekday: 1 });
    expect(fromCron("0 8 * * 7")).toMatchObject({ freq: "weekly", weekday: 0 });
    expect(fromCron("0 6 5 * *")).toMatchObject({ freq: "monthly", monthday: 5 });
    expect(fromCron("@weekly")).toMatchObject({ freq: "weekly", weekday: 0, time: "00:00" });
    expect(fromCron("*/10 * * * *")).toBeNull();
    expect(fromCron("0 8 31 * *")).toBeNull();
  });
  it("una fecha fija se muestra en la hora de Lima", () => {
    expect(scheduleOf({ cron_expr: null, run_at: "2026-12-01T13:00:00Z" })).toMatchObject({
      freq: "once",
      date: "2026-12-01",
      time: "08:00",
    });
  });
  it("describe la programación con palabras", () => {
    expect(describeSchedule({ cron_expr: "0 8 * * 1", run_at: null })).toBe("Cada lunes a las 08:00");
    expect(describeSchedule({ cron_expr: "0 6 5 * *", run_at: null })).toBe("El día 5 de cada mes a las 06:00");
    expect(describeSchedule({ cron_expr: "*/5 * * * *", run_at: null })).toBe("A medida");
  });
});

describe("validación", () => {
  it("pide nombre, espacio y hora", () => {
    expect(validateTask(form(), true)).toEqual({});
    expect(validateTask(form({ title: "  " }), true).title).toBe("tasks.err.title");
    expect(validateTask(form({ title: "x".repeat(81) }), true).title).toBe("tasks.err.title");
    expect(validateTask(form({ spaceId: "" }), true).space).toBe("tasks.err.space");
    expect(validateTask(form({ spaceId: "" }), false).space).toBeUndefined();
    expect(validateTask(form({ schedule: { ...DEFAULT_SCHEDULE, time: "" } }), true).time).toBe("tasks.err.time");
  });
  it("la fecha fija debe existir y ser futura", () => {
    const ahora = new Date("2026-11-27T12:00:00Z");
    const una = (date: string) => form({ schedule: { ...DEFAULT_SCHEDULE, freq: "once", date } });
    expect(validateTask(una(""), true, ahora).date).toBe("tasks.err.date");
    expect(validateTask(una("2026-11-26"), true, ahora).date).toBe("tasks.err.past");
    expect(validateTask(una("2026-12-01"), true, ahora).date).toBeUndefined();
  });
  it("una programación a medida conservada no se valida de nuevo", () => {
    expect(validateTask(form({ keepCadence: true, schedule: { ...DEFAULT_SCHEDULE, time: "" } }), true)).toEqual({});
  });
});

describe("tipos por rol", () => {
  it("el operador solo programa informe, boletín, aviso y orden; el administrador, todo el catálogo", () => {
    expect(kindsFor("operator")).toEqual(OPERATOR_KINDS);
    expect(kindsFor("admin")).toEqual(ADMIN_KINDS);
    expect(ADMIN_KINDS).toHaveLength(11);
    expect(OPERATOR_KINDS).not.toContain("purge");
  });
  it("los tipos de plataforma no piden espacio y los de informe siempre", () => {
    expect(needsSpace("purge", "admin")).toBe(false);
    expect(needsSpace("report", "admin")).toBe(true);
    expect(needsSpace("recalc", "admin")).toBe(false);
    expect(needsSpace("notice", "operator")).toBe(true);
  });
});

describe("tareas de aviso", () => {
  it("envía el aviso elegido y lo exige", () => {
    const f = form({ kind: "notice", noticeId: "n1" });
    expect(paramsOf(f)).toEqual({ notice_id: "n1" });
    expect(validateTask(form({ kind: "notice", noticeId: "" }), true).notice).toBe("tasks.err.notice");
    expect(validateTask(f, true).notice).toBeUndefined();
  });
});
