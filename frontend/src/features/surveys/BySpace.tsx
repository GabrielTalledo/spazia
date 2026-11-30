// Encuestas por espacio, para saltar a cada uno, y fechas de la elegida; solo con lo que entrega la API (FE-38).
// Base: la tabla de resumen del historial del prototipo; él no tenía encuestas (DLT-029).
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t, type Key } from "../../i18n";
import { formatInstant } from "../comms/model";
import { Box } from "../comms/parts";
import { usePrefs } from "../../theme/usePrefs";
import { useSurveysBySpace } from "./api";
import type { Survey } from "./model";

/** Tope de espacios consultados: cada uno es una petición. */
export const SPACES = 6;

const COUNTS: Record<"team" | "person", { key: Key; of: (s: Survey) => boolean }[]> = {
  team: [
    { key: "survey.spaces.open", of: (s) => s.status === "open" },
    { key: "survey.spaces.closed", of: (s) => s.status === "closed" },
    { key: "survey.spaces.draft", of: (s) => (s.status ?? "draft") === "draft" },
  ],
  person: [
    { key: "survey.spaces.pending", of: (s) => !s.answered },
    { key: "survey.spaces.answered", of: (s) => Boolean(s.answered) },
  ],
};

export function useChooseSpace() {
  const [, setParams] = useSearchParams();
  return (slug: string) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p);
        next.set(SPACE_PARAM, slug);
        return next;
      },
      { replace: true },
    );
}

export function SurveysBySpace({ current, answering }: { current: string; answering?: boolean }) {
  const { espacios } = useSpaces();
  const choose = useChooseSpace();
  const shown = espacios.slice(0, SPACES);
  const pages = useSurveysBySpace(shown.map((s) => s.space_id));
  const columns = COUNTS[answering ? "person" : "team"];
  if (espacios.length < 2) return null;
  const cell = (i: number, of: (s: Survey) => boolean) => {
    const page = pages[i]?.data;
    if (!page) return t(pages[i]?.isError ? "survey.spaces.unknown" : "survey.digest.loading");
    const count = page.items.filter(of).length;
    return page.next_cursor ? t("survey.spaces.atLeast", { count }) : String(count);
  };
  const aside = espacios.length > SPACES ? t("survey.spaces.first", { count: SPACES }) : null;
  return (
    <Box title={t("survey.spaces.title")} aside={aside ? <span className="text-xs text-fg-2">{aside}</span> : null}>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead scope="col">{t("news.space")}</TableHead>
            {columns.map((c) => (
              <TableHead key={c.key} scope="col" className="text-right whitespace-normal!">
                {t(c.key)}
              </TableHead>
            ))}
          </TableRow>
        </TableHeader>
        <TableBody>
          {shown.map((space, i) => (
            <TableRow key={space.space_id} data-state={space.space_id === current ? "selected" : undefined}>
              <TableHead scope="row" className="text-sm whitespace-normal! text-fg">
                <button
                  type="button"
                  aria-current={space.space_id === current || undefined}
                  onClick={() => choose(space.slug)}
                  className="min-h-6 rounded-control text-left font-medium underline-offset-2 hover:underline"
                >
                  {space.name}
                </button>
              </TableHead>
              {columns.map((c) => (
                <TableCell key={c.key} className="num text-right">
                  {cell(i, c.of)}
                </TableCell>
              ))}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Box>
  );
}

export function SurveyFacts({ survey }: { survey: Survey }) {
  const hour12 = usePrefs().hourFormat === "12h";
  const facts: [Key, string][] = [
    ["survey.facts.opens", survey.opens_at ? formatInstant(survey.opens_at, hour12) : t("survey.facts.noOpen")],
    ["survey.facts.closes", survey.closes_at ? formatInstant(survey.closes_at, hour12) : t("survey.noClose")],
  ];
  return (
    <Box title={t("survey.facts.title")}>
      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 text-sm">
        {facts.map(([key, value]) => (
          <div key={key} className="contents">
            <dt className="text-fg-2">{t(key)}</dt>
            <dd className="num break-words text-fg">{value}</dd>
          </div>
        ))}
      </dl>
    </Box>
  );
}
