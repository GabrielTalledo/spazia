// Vista del análisis (CAMBIO-022): los bloques se arman con las variables presentes, muestran el umbral usado, declaran
// lo que falta y nunca enseñan códigos internos.
import { renderToStaticMarkup } from "react-dom/server";
import { MemoryRouter } from "react-router";
import { describe, expect, it, vi } from "vitest";
import { registerMessages, t } from "../../../i18n";
import { analysisMessages } from "../../../i18n/es/analysis";
import { insightsMessages } from "../../../i18n/es/insights";
import Details from "./Details";
import { analysis } from "./fixture";
import { onlyVariables } from "./scales";
import { SummaryCards } from "./SummaryCards";

registerMessages(analysisMessages);
registerMessages(insightsMessages);

vi.mock("../../../app/useSession", () => ({
  useMe: () => ({ user_id: "u", display_name: "Ana Quispe", role: "operator" }),
}));

const text = (node: React.ReactNode) => {
  const box = document.createElement("div");
  box.innerHTML = renderToStaticMarkup(<MemoryRouter>{node}</MemoryRouter>);
  return box.textContent ?? "";
};
const titles = [
  "episodes",
  "days",
  "calendar",
  "exposure",
  "profile",
  "variability",
  "occupancy",
  "relations",
  "decide",
];

describe("vista del análisis", () => {
  it("muestra todos los bloques sin códigos internos ni persona-horas", () => {
    const a = analysis(7);
    const shown = text(
      <>
        <SummaryCards a={a} compare={false} />
        <Details a={a} />
      </>,
    );
    for (const block of titles) expect(shown).toContain(t(`insights.${block}.title` as "insights.days.title"));
    expect(shown).not.toMatch(/uv_index|relative_humidity|very_high|heat_|undefined|NaN|persona-hora|insights\./i);
  });

  it("con una sola variable declara lo que falta en cada bloque que lo necesita", () => {
    const a = onlyVariables(analysis(7), new Set(["uv_index", "temperature", "occupancy"]));
    const shown = text(<Details a={a} />);
    expect(shown).toContain(t("insights.relations.none"));
    expect(shown).toContain(t("insights.occupancy.off"));
    expect(shown).not.toContain("NaN");
  });
});
