import { describe, expect, it } from "vitest";
import { ProblemError } from "../../api/http";
import { nextStatuses, validDescription } from "../incidents/model";
import type { WorkItemDetail } from "./api";
import { eventValue, isOverdue, neighbour, parseChecks, problemMessage, sortItems } from "./model";

const item = (title: string, priority: WorkItemDetail["priority"], due_on: string | null) =>
  ({ title, priority, due_on, status: "todo", checks_total: 0, checks_done: 0 }) as WorkItemDetail;

describe("tablero de tareas", () => {
  it("ordena por prioridad y luego por fecha límite, sin fecha al final", () => {
    const sorted = sortItems([
      item("c", "low", "2026-01-01"),
      item("b", "high", null),
      item("a", "high", "2026-03-01"),
    ]);
    expect(sorted.map((i) => i.title)).toEqual(["a", "b", "c"]);
  });

  it("marca vencida solo la tarea sin hacer con fecha anterior a hoy en Lima", () => {
    const now = Date.parse("2026-03-02T03:00:00Z"); // en Lima aún es 1 de marzo
    expect(isOverdue({ due_on: "2026-03-01", status: "todo" }, now)).toBe(false);
    expect(isOverdue({ due_on: "2026-02-28", status: "todo" }, now)).toBe(true);
    expect(isOverdue({ due_on: "2026-02-28", status: "done" }, now)).toBe(false);
  });

  it("mueve con el teclado sin salir del tablero", () => {
    expect(neighbour("todo", -1)).toBeNull();
    expect(neighbour("todo", 1)).toBe("in_progress");
    expect(neighbour("done", 1)).toBeNull();
  });

  it("dice cuántos puntos faltan al rechazar el cierre (SPEC-029 R10)", () => {
    const rejected = new ProblemError(422, { status: 422 } as ProblemError["problem"]);
    expect(problemMessage(rejected, { toDone: true, pending: 2 })).toEqual({
      key: "board.problem.checks.other",
      params: { n: 2 },
    });
  });

  it("el historial no muestra identificadores ni códigos desconocidos", () => {
    expect(eventValue("assignee_changed", "00000000-0000-4000-8000-000000000009")).toBeNull();
    expect(eventValue("status_changed", "in_progress")).toEqual({ key: "board.status.inProgress" });
    expect(eventValue("status_changed", "archived_x")).toBeNull();
    expect(eventValue("linked_alert", "00000000-0000-4000-8000-000000000009")).toBeNull();
  });

  it("acota la lista inicial a 30 puntos de 120 caracteres", () => {
    expect(parseChecks(" uno \n\n dos ")).toEqual(["uno", "dos"]);
    expect(parseChecks("x\n".repeat(31))).toBeNull();
    expect(parseChecks("y".repeat(121))).toBeNull();
  });

  it("las incidencias cerradas no cambian y la descripción tiene mínimo", () => {
    expect(nextStatuses("resolved")).toEqual([]);
    expect(validDescription("  corta  ")).toBe(false);
    expect(validDescription("El aro está suelto")).toBe(true);
  });
});
