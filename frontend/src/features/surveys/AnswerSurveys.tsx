// Encuestas abiertas para quien usa el espacio: cuáles faltan por responder y su formulario (FE-38).
// Base: la bandeja de avisos (lista y detalle); el prototipo no tenía encuestas (DLT-029).
import { ChevronRight, ClipboardList, MousePointerClick } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { MasterDetail } from "../comms/MasterDetail";
import { MoreButton } from "../comms/MoreButton";
import { Box } from "../comms/parts";
import { AnswerForm } from "./AnswerForm";
import { useSurveys } from "./api";
import { ListState } from "./ListState";

export function AnswerSurveys({ spaceId }: { spaceId: string }) {
  const list = useSurveys(spaceId);
  const [open, setOpen] = useState<string | null>(null);
  return (
    <MasterDetail
      list={
        <Box title={t("survey.open.title")}>
          <ListState list={list} icon={ClipboardList} titleKey="survey.open.empty" hintKey="survey.open.emptyHint">
            <ul className="grid divide-y divide-border">
              {list.items.map((s) => (
                <li key={s.survey_id}>
                  <button
                    type="button"
                    aria-current={open === s.survey_id || undefined}
                    onClick={() => setOpen(s.survey_id ?? null)}
                    className={cn(
                      "flex min-h-12 w-full items-center gap-3 rounded-control px-2 py-1.5 text-left transition-colors duration-(--dur-fast)",
                      open === s.survey_id ? "bg-accent-soft" : "hover:bg-hover",
                    )}
                  >
                    <span className="grid min-w-0 flex-1">
                      <span className="truncate text-sm font-medium text-fg">{s.title}</span>
                      <span className="num text-xs text-fg-2">
                        {t("survey.open.questions", { count: s.questions.length })}
                      </span>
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
      }
      detailKey={open ?? undefined}
      detail={open ? <AnswerForm spaceId={spaceId} surveyId={open} onClose={() => setOpen(null)} /> : null}
      pick={
        list.items.length
          ? { icon: MousePointerClick, title: t("survey.open.pick"), hint: t("survey.open.pickHint") }
          : null
      }
    />
  );
}
