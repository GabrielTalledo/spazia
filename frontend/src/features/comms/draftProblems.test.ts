import { describe, expect, it } from "vitest";
import { ApiError, ProblemError } from "../../api/http";
import { draftFailure, draftProblems } from "./draftProblems";

const invalid = (...fields: string[]) =>
  new ProblemError(400, { status: 400, errors: fields.map((field) => ({ field, message: "x" })) });

describe("rechazos de la redacción asistida", () => {
  it("lleva cada campo rechazado a su motivo del catálogo", () => {
    expect(draftProblems(invalid("fact.summary", "fact.ends_at", "audience"))).toEqual({
      summary: "assistant.draft.summaryInvalid",
      range: "assistant.draft.rangeInvalid",
      audience: "assistant.draft.audienceInvalid",
    });
    expect(draftProblems(invalid("fact.starts_at"))).toEqual({ range: "assistant.draft.rangeInvalid" });
  });

  it("ignora campos desconocidos y errores que no son de validación", () => {
    expect(draftProblems(invalid("kind", "fact.closure_id"))).toEqual({});
    expect(draftProblems(new ProblemError(409, { status: 409 }))).toEqual({});
    expect(draftProblems(new Error("red"))).toEqual({});
  });

  it("elige el mensaje general según el rechazo", () => {
    expect(draftFailure(invalid("fact.ends_at"))).toBe("assistant.draft.invalid");
    expect(draftFailure(invalid("kind"))).toBe("assistant.draft.invalidOther");
    expect(draftFailure(new ApiError(403))).toBe("assistant.draft.denied");
    expect(draftFailure(new ApiError(429))).toBe("assistant.draft.rate");
    expect(draftFailure(new ApiError(500))).toBe("assistant.draft.error");
  });
});
