// Reglas de las encuestas: validación, orden, cuerpo y respuestas completas (FE-38).
import { describe, expect, it } from "vitest";
import {
  bars,
  blankQuestion,
  missingAnswers,
  move,
  responseBody,
  surveyBody,
  surveyDraft,
  validateSurvey,
  headline,
  preferred,
  questionsText,
  type Survey,
} from "./model";

const survey: Survey = {
  title: "Tu visita",
  questions: [
    { question_id: "a", kind: "single_choice", prompt: "¿Volverías?", options: ["Sí", "No"] },
    { question_id: "b", kind: "scale", prompt: "Limpieza" },
  ],
};

describe("encuestas", () => {
  it("exige título, texto de cada pregunta, opciones completas y un cierre futuro", () => {
    expect(validateSurvey(surveyDraft(survey), 0)).toEqual({});
    const bad = { title: "", closes: "2020-01-01T10:00", questions: [blankQuestion(7)] };
    expect(Object.keys(validateSurvey(bad, Date.now())).sort()).toEqual(["closes", "o7", "q7", "title"]);
  });

  it("mueve sin salirse y no envía opciones en una escala", () => {
    expect(move([1, 2, 3], 0, 1)).toEqual([2, 1, 3]);
    expect(move([1, 2, 3], 0, -1)).toEqual([1, 2, 3]);
    expect(surveyBody(surveyDraft(survey)).questions[1]).toEqual({ kind: "scale", prompt: "Limpieza" });
  });

  it("arma la respuesta solo cuando está completa", () => {
    expect(missingAnswers(survey, { a: 0 })).toEqual(["b"]);
    expect(responseBody(survey, { a: 0, b: 4 }).answers).toEqual([
      { question_id: "a", option_index: 0 },
      { question_id: "b", scale_value: 4 },
    ]);
  });

  it("calcula porcentajes y resalta la opción más elegida", () => {
    const items = bars(survey.questions[0]!, [3, 1], (count, percent) => `${count}/${percent}`);
    expect(items.map((i) => [i.display, i.highlight])).toEqual([
      ["3/75", true],
      ["1/25", false],
    ]);
  });
});

describe("selección y repaso", () => {
  const survey = (survey_id: string, status: "draft" | "open") => ({ survey_id, status, title: "", questions: [] });

  it("prefiere la primera con resultados y, si no hay, la primera", () => {
    expect(preferred([survey("a", "draft"), survey("b", "open")])).toBe("b");
    expect(preferred([survey("a", "draft")])).toBe("a");
    expect(preferred([])).toBeUndefined();
  });

  it("cuenta en singular y en plural", () => {
    expect(questionsText(1)[0]).toBe("survey.open.questionsOne");
    expect(questionsText(2)[0]).toBe("survey.open.questions");
  });

  it("destaca el promedio de una escala o la opción más elegida", () => {
    const scale = { question_id: "q", kind: "scale" as const, prompt: "" };
    const choice = { ...scale, kind: "single_choice" as const, options: ["Sí", "No"] };
    expect(headline(scale, { question_id: "q", counts: [0, 0, 1, 0, 0], mean: 3 })).toEqual({ mean: 3 });
    expect(headline(choice, { question_id: "q", counts: [3, 1], mean: null })).toEqual({ option: "Sí", percent: 75 });
    expect(headline(choice, undefined)).toBeNull();
  });
});
