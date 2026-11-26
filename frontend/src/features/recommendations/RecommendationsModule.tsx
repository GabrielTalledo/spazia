// Módulo «Consejos para ahora» del panel: índice de condición con el componente que lo determina y los consejos vigentes con su
// regla y su fuente. Se relee cuando el flujo cambia el estado actual y los consejos tienen más de un minuto; sin sondeo.
// Base: RecommendationsCard del panel del MVP.
import { useQuery } from "@tanstack/react-query";
import { Info, ShieldAlert, TriangleAlert } from "lucide-react";
import { useEffect } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { useActiveSpace } from "../../app/useSpaces";
import { registerMessages, t } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import { useCurrent } from "../../routes/panel/hooks/usePanelData";
import { Module, ModuleNote } from "../../routes/panel/Module";
import { formatAge } from "../../routes/panel/lib/format";
import { listRecommendations, type RecommendationLevel } from "./api";
import { recommendationsMessages } from "./messages";
import { LEVEL, REFRESH_AFTER_MS, indexView, ruleOf, shouldRefresh, sortRecommendations, stillValid } from "./model";

registerMessages(recommendationsMessages);

const ICONO = { info: Info, caution: TriangleAlert, warning: ShieldAlert } as const satisfies Record<
  RecommendationLevel,
  unknown
>;
const ICONO_TONO = { info: "text-accent", caution: "text-warn", warning: "text-critical" } as const;

function IndexSummary({ spaceId }: { spaceId: string }) {
  const actual = useCurrent(spaceId);
  if (actual.status !== "success") return <Skeleton className="h-10" />;
  const v = indexView(actual.data.condition_index);
  return (
    <div className="flex flex-col gap-1 rounded-control border border-border px-2 py-1.5">
      <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1">
        <span className="text-sm text-fg-2">{t("recs.index.label")}</span>
        {v.level ? (
          <Badge tone={v.level.tone}>{t(v.level.key)}</Badge>
        ) : (
          <Badge tone="nodata">{t("recs.index.none")}</Badge>
        )}
      </div>
      {v.level ? (
        <p className="text-xs text-fg-2">
          {v.by ? <span className="text-fg">{t(v.by)}</span> : null}
          {v.by ? " · " : null}
          <span className="num">
            {t("recs.index.parts", {
              uv: v.uv ? t(v.uv) : t("recs.index.none"),
              heat: v.heat ? t(v.heat) : t("recs.index.none"),
            })}
          </span>
          {v.step ? <span className="block">{t("recs.index.step")}</span> : null}
        </p>
      ) : (
        <p className="text-xs text-fg-2">{t("recs.index.noneHint")}</p>
      )}
    </div>
  );
}

export default function RecommendationsModule() {
  const espacio = useActiveSpace();
  const id = espacio.space_id;
  const ahora = useNow();
  const consejos = useQuery({
    queryKey: ["recommendations", id],
    queryFn: ({ signal }) => listRecommendations(id, { signal }),
    staleTime: REFRESH_AFTER_MS,
    gcTime: 10 * REFRESH_AFTER_MS,
  });
  const version = useCurrent(id).data?.version;
  const { dataUpdatedAt, refetch, isFetching } = consejos;
  useEffect(() => {
    if (version === undefined || isFetching || dataUpdatedAt === 0) return;
    if (shouldRefresh(dataUpdatedAt, Date.now())) void refetch();
    // Solo un cambio de versión del estado actual dispara la relectura.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [version]);

  const lista = consejos.data ? sortRecommendations(stillValid(consejos.data, ahora)) : [];

  return (
    <Module title={t("recs.title")}>
      <IndexSummary spaceId={id} />
      {consejos.status === "pending" ? (
        <div className="flex flex-col gap-1.5" aria-hidden="true">
          <Skeleton className="h-8" />
          <Skeleton className="h-8" />
        </div>
      ) : consejos.status === "error" ? (
        <ModuleNote
          title={t("recs.error.title")}
          hint={t("recs.error.hint")}
          action={
            <Button variant="outline" onClick={() => void consejos.refetch()}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : lista.length === 0 ? (
        <ModuleNote title={t("recs.empty.title")} hint={t("recs.empty.hint")} />
      ) : (
        <>
          <ul aria-label={t("recs.list.label")} className="flex flex-col gap-1.5">
            {lista.map((r, i) => {
              const Icono = ICONO[r.level];
              const regla = ruleOf(r.code);
              return (
                <li key={`${r.code}-${i}`} className="datum-flash flex gap-2 rounded-control bg-sunken px-2 py-1.5">
                  <Icono size={16} aria-hidden="true" className={`mt-0.5 shrink-0 ${ICONO_TONO[r.level]}`} />
                  <div className="flex min-w-0 flex-col gap-0.5">
                    <p className="text-sm text-fg">
                      <span className="sr-only">{t("recs.levelPrefix", { level: t(LEVEL[r.level].key) })}</span>
                      {r.message}
                    </p>
                    <p className="text-xs text-fg-2">
                      {regla.source ? t("recs.source", { rule: t(regla.key), source: t(regla.source) }) : t(regla.key)}
                    </p>
                  </div>
                </li>
              );
            })}
          </ul>
          <p className="num text-xs text-fg-2">
            {t("recs.updated", { age: formatAge((ahora - dataUpdatedAt) / 1000) })}
          </p>
        </>
      )}
    </Module>
  );
}
