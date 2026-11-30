// Encuestas abiertas para quien usa el espacio: cuáles faltan por responder y su formulario (FE-38).
// Base: la bandeja de avisos (lista y detalle); el prototipo no tenía encuestas (DLT-029).
import { ChevronRight, ClipboardList, MessageSquareWarning } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { Badge } from "../../components/ui/Badge";
import { registerMessages, t } from "../../i18n";
import { boardMessages } from "../../i18n/es/board";
import { cn } from "../../lib/cn";
import { MasterDetail, useDefaultDetail } from "../comms/MasterDetail";
import { MoreButton } from "../comms/MoreButton";
import { Box } from "../comms/parts";
import { MyIncidents } from "../incidents/MyIncidents";
import { OtherSpaces } from "./OtherSpaces";
import { AnswerForm } from "./AnswerForm";
import { useSurveys } from "./api";
import { SurveyFacts, SurveysBySpace } from "./BySpace";
import { ListState } from "./ListState";
import { questionsText } from "./model";
import { MySurveys } from "./Overview";

registerMessages(boardMessages);

/** El otro canal para opinar: lo que la persona ya reportó y cómo se atendió (FE-20). */
function MyReports({ slug }: { slug: string }) {
  const { espacios } = useSpaces();
  return (
    <>
      <MyIncidents spaceName={(id) => espacios.find((e) => e.space_id === id)?.name} />
      <Button asChild variant="outline" className="self-start">
        <Link to={`/ops/incidents?${SPACE_PARAM}=${encodeURIComponent(slug)}`}>
          <MessageSquareWarning size={14} aria-hidden="true" />
          {t("survey.mine.report")}
        </Link>
      </Button>
    </>
  );
}

export function AnswerSurveys({ spaceId }: { spaceId: string }) {
  const list = useSurveys(spaceId);
  const space = useSpaces().espacios.find((e) => e.space_id === spaceId);
  const [open, setOpen] = useState<string | null>(null);
  const first = (list.items.find((s) => !s.answered) ?? list.items[0])?.survey_id;
  const { shown, dismiss } = useDefaultDetail(open, first, spaceId);
  const current = list.items.find((s) => s.survey_id === shown);
  return (
    <MasterDetail
      fit
      columns="xl:grid-cols-[minmax(320px,380px)_minmax(0,1fr)]"
      list={
        <>
          <Box title={t("survey.open.title")}>
            <ListState list={list} icon={ClipboardList} titleKey="survey.open.empty" hintKey="survey.open.emptyHint">
              <ul className="grid divide-y divide-border">
                {list.items.map((s) => (
                  <li key={s.survey_id}>
                    <button
                      type="button"
                      aria-current={shown === s.survey_id || undefined}
                      onClick={() => setOpen(s.survey_id ?? null)}
                      className={cn(
                        "flex min-h-12 w-full items-center gap-3 rounded-control px-2 py-1.5 text-left transition-colors duration-(--dur-fast)",
                        shown === s.survey_id ? "bg-accent-soft" : "hover:bg-hover",
                      )}
                    >
                      <span className="grid min-w-0 flex-1">
                        <span className="truncate text-sm font-medium text-fg">{s.title}</span>
                        <span className="num text-xs text-fg-2">{t(...questionsText(s.questions.length))}</span>
                      </span>
                      <Badge tone={s.answered ? "ok" : "accent"}>
                        {t(s.answered ? "survey.open.answered" : "survey.open.pending")}
                      </Badge>
                      <ChevronRight size={14} aria-hidden="true" className="shrink-0 text-fg-3" />
                    </button>
                  </li>
                ))}
              </ul>
            </ListState>
            <MoreButton
              more={list.hasNextPage}
              busy={list.isFetchingNextPage}
              onClick={() => void list.fetchNextPage()}
            />
          </Box>
          {list.items.length ? (
            <MySurveys surveys={list.items} space={space?.name ?? ""} more={list.hasNextPage} />
          ) : null}
          {current ? <SurveyFacts survey={current} /> : null}
          <SurveysBySpace current={spaceId} answering />
        </>
      }
      detailKey={shown ?? undefined}
      detail={
        shown ? (
          <AnswerForm
            key={shown}
            spaceId={spaceId}
            surveyId={shown}
            onClose={() => {
              dismiss();
              setOpen(null);
            }}
          />
        ) : null
      }
      aside={
        <>
          <OtherSpaces current={spaceId} answering onOpen={setOpen} />
          <MyReports slug={space?.slug ?? ""} />
        </>
      }
      pick={
        list.items.length
          ? { icon: ClipboardList, title: t("survey.open.pick"), hint: t("survey.open.pickHint") }
          : null
      }
    />
  );
}
