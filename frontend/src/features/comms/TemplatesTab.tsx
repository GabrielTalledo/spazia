// Pestaña «Plantillas»: mensajes reutilizables del espacio con alta, edición y baja (FE-33).
import { FileText, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Toast } from "../notifications/parts";
import type { MessageTemplate } from "./api";
import { useTemplates } from "./hooks";
import { KIND_LABEL } from "./model";
import { Box, Rows } from "./parts";
import { TemplateForm } from "./TemplateForm";

export function TemplatesTab({ spaceId }: { spaceId: string }) {
  const lista = useTemplates(spaceId);
  const [abierta, setAbierta] = useState<MessageTemplate | "nueva" | null>(null);
  const [hecho, setHecho] = useState<string | null>(null);
  const items = lista.data?.items ?? [];
  const abrir = (p: MessageTemplate | "nueva") => {
    setAbierta(p);
    setHecho(null);
  };

  const cuerpo = () => {
    if (lista.status === "pending") return <Rows />;
    if (lista.status === "error")
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t("comms.tpl.error")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
        />
      );
    if (items.length === 0)
      return (
        <div className="flex flex-1 flex-col *:flex-1 *:justify-center">
          <EmptyState icon={FileText} title={t("comms.tpl.empty")} hint={t("comms.tpl.emptyHint")} />
        </div>
      );
    return (
      <ul className="grid gap-1">
        {items.map((p) => {
          const activa = abierta !== "nueva" && abierta?.template_id === p.template_id;
          return (
            <li key={p.template_id}>
              <button
                type="button"
                aria-current={activa || undefined}
                onClick={() => abrir(p)}
                className={cn(
                  "grid w-full min-w-0 gap-0.5 rounded-control border px-2 py-1.5 text-left transition-colors duration-(--dur-fast) motion-reduce:transition-none",
                  activa ? "border-accent bg-accent-soft" : "border-border hover:bg-hover",
                )}
              >
                <span className="flex items-center justify-between gap-2">
                  <span className="truncate text-sm font-medium text-fg">{p.name}</span>
                  <span className="shrink-0 text-xs text-fg-2">{t(KIND_LABEL[p.kind])}</span>
                </span>
                <span className="truncate text-xs text-fg-2">{p.title_template}</span>
              </button>
            </li>
          );
        })}
      </ul>
    );
  };

  return (
    <div
      className={cn(
        "grid gap-(--gap) max-xl:items-start lg:flex-1",
        abierta && "xl:grid-cols-[minmax(0,1fr)_minmax(360px,560px)]",
      )}
    >
      <Box
        title={t("comms.tpl.list")}
        className={abierta ? "max-xl:order-2" : undefined}
        aside={
          <Button onClick={() => abrir("nueva")}>
            <Plus size={14} aria-hidden="true" />
            {t("comms.tpl.new")}
          </Button>
        }
      >
        <Toast text={hecho} collapse />
        {cuerpo()}
      </Box>
      {abierta ? (
        <TemplateForm
          key={abierta === "nueva" ? "nueva" : abierta.template_id}
          spaceId={spaceId}
          template={abierta === "nueva" ? null : abierta}
          onClose={() => setAbierta(null)}
          onDone={(texto) => {
            setAbierta(null);
            setHecho(texto);
          }}
        />
      ) : null}
    </div>
  );
}
