// Pestaña «Avisos»: historial con vigencia y entrega, y panel lateral para redactar o revisar (FE-28, FE-29, FE-35).
import { Megaphone, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { ApiError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t, type Key } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Notice } from "./api";
import { DeliveryPanel } from "./DeliveryPanel";
import { useNotices } from "./hooks";
import { noticeState, type NoticeState } from "./model";
import { NoticeForm } from "./NoticeForm";
import { NoticeList } from "./NoticeList";
import { NoticeOverview } from "./NoticeOverview";
import { Box, Rows } from "./parts";

const FILTERS: Record<"all" | NoticeState, Key> = {
  all: "comms.filter.all",
  active: "comms.state.active",
  draft: "comms.state.draft",
  pending_approval: "comms.state.pending_approval",
  expired: "comms.state.expired",
  archived: "comms.state.archived",
};
type Filter = keyof typeof FILTERS;

export function NoticesTab({ spaceId }: { spaceId: string }) {
  const lista = useNotices(spaceId);
  const ahora = useNow();
  const [filtro, setFiltro] = useState<Filter>("all");
  const [abierto, setAbierto] = useState<Notice | "nuevo" | null>(null);
  const [hecho, setHecho] = useState<string | null>(null);
  const todos = lista.data ?? [];
  const visibles = filtro === "all" ? todos : todos.filter((n) => noticeState(n, ahora) === filtro);
  const abrir = (n: Notice | "nuevo" | null) => {
    setAbierto(n);
    setHecho(null);
  };
  const vetado = lista.error instanceof ApiError && lista.error.status === 403;

  const cuerpo = () => {
    if (lista.status === "pending") return <Rows />;
    if (lista.status === "error")
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t(vetado ? "comms.denied" : "comms.error")}
          hint={t(vetado ? "comms.deniedHint" : "state.errorHint")}
          action={vetado ? undefined : <Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
        />
      );
    if (todos.length === 0)
      return <EmptyState icon={Megaphone} title={t("comms.notices.empty")} hint={t("comms.notices.emptyHint")} />;
    if (visibles.length === 0) return <p className="py-3 text-sm text-fg-2">{t("comms.notices.noneFiltered")}</p>;
    return (
      <NoticeList
        notices={visibles}
        now={ahora}
        selected={abierto && abierto !== "nuevo" ? abierto.notice_id : undefined}
        onOpen={abrir}
      />
    );
  };

  return (
    <div className="grid gap-(--gap) max-xl:items-start lg:flex-1 xl:grid-cols-[minmax(0,1fr)_minmax(360px,440px)]">
      <Box
        title={t("comms.notices.history")}
        className={abierto ? "max-xl:order-2" : undefined}
        aside={
          <div className="flex flex-wrap items-center gap-2">
            <label className="flex items-center gap-1 text-sm text-fg-2">
              {t("comms.notices.filter")}
              <NativeSelect value={filtro} onChange={(e) => setFiltro(e.target.value as Filter)}>
                {Object.entries(FILTERS).map(([valor, clave]) => (
                  <option key={valor} value={valor}>
                    {t(clave)}
                  </option>
                ))}
              </NativeSelect>
            </label>
            <Button onClick={() => abrir("nuevo")} disabled={vetado}>
              <Plus size={14} aria-hidden="true" />
              {t("comms.notices.new")}
            </Button>
          </div>
        }
      >
        <Toast text={hecho} collapse />
        {cuerpo()}
      </Box>
      {abierto ? (
        <div
          className="flex min-w-0 flex-col gap-(--gap) *:last:flex-1"
          key={abierto === "nuevo" ? "nuevo" : abierto.notice_id}
        >
          {abierto !== "nuevo" && abierto.status !== "draft" ? <DeliveryPanel notice={abierto} /> : null}
          <NoticeForm
            spaceId={spaceId}
            notice={abierto === "nuevo" ? null : abierto}
            onClose={() => setAbierto(null)}
            onDone={(texto) => {
              setAbierto(null);
              setHecho(texto);
            }}
          />
        </div>
      ) : lista.status === "success" ? (
        <NoticeOverview notices={todos} now={ahora} onOpen={abrir} />
      ) : null}
    </div>
  );
}
