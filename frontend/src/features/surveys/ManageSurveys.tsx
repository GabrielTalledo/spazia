// Encuestas para el equipo del espacio: lista, repaso de las demás y panel con editor o resultados (FE-38).
import { ClipboardList, Plus } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { MasterDetail, useDefaultDetail } from "../comms/MasterDetail";
import { formatInstant } from "../comms/model";
import { MoreButton } from "../comms/MoreButton";
import { Box } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { usePrefs } from "../../theme/usePrefs";
import { useSurveys } from "./api";
import { SurveysBySpace } from "./BySpace";
import { ListState } from "./ListState";
import { preferred, questionsText, SURVEY_TONE, type Survey } from "./model";
import { OtherSpaces } from "./OtherSpaces";
import { SurveyDigest } from "./Overview";
import { SurveyEditor } from "./SurveyEditor";
import { SurveyResultsPanel } from "./SurveyResultsPanel";

const COLUMNS = ["survey.col.title", "survey.col.questions", "survey.col.closes", "survey.col.state"] as const;
const CELL = "max-md:h-auto max-md:p-0 max-md:whitespace-normal";

function SurveyTable({
  items,
  selected,
  onOpen,
}: {
  items: Survey[];
  selected?: string;
  onOpen: (id: string) => void;
}) {
  const hour12 = usePrefs().hourFormat === "12h";
  return (
    <Table className="max-md:block">
      <TableHeader className="max-md:sr-only">
        <TableRow>
          {COLUMNS.map((c) => (
            <TableHead key={c} scope="col">
              {t(c)}
            </TableHead>
          ))}
        </TableRow>
      </TableHeader>
      <TableBody className="max-md:block">
        {items.map((s) => (
          <TableRow
            key={s.survey_id}
            data-state={selected === s.survey_id ? "selected" : undefined}
            className="max-md:flex max-md:flex-wrap max-md:items-center max-md:gap-x-3 max-md:py-1.5"
          >
            <TableCell className="w-1/2 min-w-48 whitespace-normal! max-md:h-auto max-md:w-full max-md:max-w-full max-md:p-0">
              <button
                type="button"
                aria-current={selected === s.survey_id || undefined}
                onClick={() => onOpen(s.survey_id ?? "")}
                className="line-clamp-2 min-h-6 max-w-full rounded-control text-left font-medium break-words underline-offset-2 hover:underline"
              >
                {s.title}
              </button>
            </TableCell>
            <TableCell className={`num text-fg-2 ${CELL}`}>
              <span className="md:hidden">{t(...questionsText(s.questions.length))}</span>
              <span className="max-md:hidden">{s.questions.length}</span>
            </TableCell>
            <TableCell className={`num text-fg-2 ${CELL}`}>
              {s.closes_at ? formatInstant(s.closes_at, hour12) : t("survey.noClose")}
            </TableCell>
            <TableCell className={CELL}>
              <Badge tone={SURVEY_TONE[s.status ?? "draft"]}>{t(`survey.state.${s.status ?? "draft"}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

export function ManageSurveys({ spaceId }: { spaceId: string }) {
  const list = useSurveys(spaceId);
  const [open, setOpen] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const { shown, dismiss } = useDefaultDetail(open, preferred(list.items), spaceId);
  const current = list.items.find((s) => s.survey_id === shown) ?? null;
  const show = (next: string | null) => {
    setOpen(next);
    setDone(null);
  };
  const close = () => {
    dismiss();
    show(null);
  };
  const finish = (text: string) => {
    close();
    setDone(text);
  };
  const editing = current ? (current.status ?? "draft") === "draft" : shown === "new";
  const some = list.items.length > 0;

  return (
    <MasterDetail
      fit
      columns="xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
      aside={<SurveysBySpace current={spaceId} />}
      list={
        <>
          <Box
            title={t("survey.list")}
            aside={
              <Button onClick={() => show("new")}>
                <Plus size={14} aria-hidden="true" />
                {t("survey.new")}
              </Button>
            }
          >
            <Toast text={done} collapse />
            <ListState list={list} icon={ClipboardList} titleKey="survey.empty" hintKey="survey.emptyHint">
              <SurveyTable items={list.items} selected={current?.survey_id} onOpen={show} />
            </ListState>
            <MoreButton
              more={list.hasNextPage}
              busy={list.isFetchingNextPage}
              onClick={() => void list.fetchNextPage()}
            />
          </Box>
          {some ? (
            <SurveyDigest spaceId={spaceId} surveys={list.items} selected={current?.survey_id} onOpen={show} />
          ) : null}
          <OtherSpaces current={spaceId} onOpen={show} />
        </>
      }
      detailKey={shown ?? undefined}
      detail={
        editing ? (
          <SurveyEditor key={shown} spaceId={spaceId} survey={current} onClose={close} onDone={finish} />
        ) : current ? (
          <SurveyResultsPanel key={shown} spaceId={spaceId} survey={current} onClose={close} onDone={finish} />
        ) : null
      }
      pick={some ? { icon: ClipboardList, title: t("survey.pick"), hint: t("survey.pickHint") } : null}
    />
  );
}
