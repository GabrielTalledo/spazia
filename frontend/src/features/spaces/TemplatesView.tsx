// Vista `/admin/space-templates` (FE-81, RF-27, SPEC-030 R5-R7): plantillas activas o archivadas en tarjetas, con alta,
// edición (versión nueva), duplicado, archivo con confirmación y reactivación.
// Base: `SpacesAdminView` (cabecera, aviso y estados) y las tarjetas del inventario de activos; el MVP no tenía plantillas.
import { Archive, ArchiveRestore, Copy, LayoutTemplate, Pencil, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../../components/ui/AlertDialog";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import { cn } from "../../lib/cn";
import { Notice } from "../bookings/parts";
import { spacesMessages } from "./messages";
import { useTemplateStatus, useTemplates, type SpaceTemplate, type TemplateStatus } from "./TemplateApi";
import { TemplateForm, type FormMode } from "./TemplateForm";
import { KIND_KEY, saveError } from "./TemplateModel";
import { useOpener } from "../assets/useReturnFocus";

registerMessages(spacesMessages);
registerMessages(assetsMessages);

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="grid gap-0.5">
      <dt className="text-xs text-fg-2">{label}</dt>
      <dd className="num text-sm text-fg">{value}</dd>
    </div>
  );
}

function TemplateCard({
  tpl,
  onEdit,
  onCopy,
  onStatus,
  busy,
}: {
  tpl: SpaceTemplate;
  onEdit: () => void;
  onCopy: () => void;
  onStatus: () => void;
  busy: boolean;
}) {
  const p = tpl.profile;
  const archived = tpl.status === "archived";
  const slot = (p.booking_policy as { slot_minutes?: number } | undefined)?.slot_minutes;
  const action = (label: Key, Icon: typeof Pencil, onClick: () => void, disabled = false) => (
    <Button
      variant="ghost"
      size="icon"
      aria-label={t(label, { name: tpl.name })}
      title={t(label, { name: tpl.name })}
      disabled={disabled}
      onClick={onClick}
    >
      <Icon size={16} aria-hidden="true" />
    </Button>
  );
  return (
    <li
      className={cn(
        "flex flex-col gap-3 rounded-card border border-border bg-surface p-(--pad-card) transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-y-1 starting:opacity-0 motion-reduce:transition-none",
        archived && "bg-sunken",
      )}
    >
      <div className="flex items-start justify-between gap-2">
        <div className="grid min-w-0 gap-1">
          <h2 className="truncate text-base font-semibold text-fg">{tpl.name}</h2>
          <div className="flex flex-wrap items-center gap-1.5 text-xs text-fg-2">
            <span className="num">
              {tpl.version
                ? t("templates.kindVersion", { kind: t(KIND_KEY[tpl.template_kind]), n: tpl.version })
                : t(KIND_KEY[tpl.template_kind])}
            </span>
            {tpl.system ? <Badge tone="accent">{t("templates.system")}</Badge> : null}
            {archived ? <Badge tone="nodata">{t("templates.archivedTag")}</Badge> : null}
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-0.5">
          {archived ? null : action("templates.editNamed", Pencil, onEdit)}
          {action("templates.copyNamed", Copy, onCopy)}
          {action(
            archived ? "templates.restoreNamed" : "templates.archiveNamed",
            archived ? ArchiveRestore : Archive,
            onStatus,
            busy,
          )}
        </div>
      </div>
      <p className={cn("line-clamp-2 text-sm", tpl.description ? "text-fg-2" : "text-fg-3 italic")}>
        {tpl.description || t("templates.noDescription")}
      </p>
      <dl className="mt-auto grid grid-cols-2 gap-2 border-t border-border pt-2 sm:grid-cols-4">
        <Stat label={t("templates.capacity")} value={String(p.capacity)} />
        <Stat
          label={t("templates.booking")}
          value={p.reservable && slot ? t("templates.bookingYes", { n: slot }) : t("templates.bookingNo")}
        />
        <Stat label={t("templates.variables")} value={String(p.variables.length)} />
        <Stat label={t("templates.rules")} value={String(p.alert_rules.length)} />
      </dl>
    </li>
  );
}

function Loading() {
  return (
    <div aria-hidden="true" className="grid gap-(--gap) sm:grid-cols-2 xl:grid-cols-3">
      <Skeleton className="h-44" />
      <Skeleton className="h-44" />
      <Skeleton className="h-44" />
    </div>
  );
}

export default function TemplatesView() {
  const [status, setStatus] = useState<TemplateStatus>("active");
  const list = useTemplates(status);
  const change = useTemplateStatus();
  const [form, setForm] = useState<FormMode | null>(null);
  const opener = useOpener();
  const [asking, setAsking] = useState<{ open: boolean; tpl?: SpaceTemplate }>({ open: false });
  const [notice, setNotice] = useState<{ kind: "ok" | "error"; key: Key } | null>(null);
  const items = list.data ?? [];

  const setState = (tpl: SpaceTemplate, next: TemplateStatus) => {
    if (!tpl.template_id) return;
    setNotice(null);
    change.mutate(
      { id: tpl.template_id, status: next },
      {
        onSuccess: () =>
          setNotice({ kind: "ok", key: next === "archived" ? "templates.archived" : "templates.restored" }),
        onError: (e) => setNotice({ kind: "error", key: saveError(e, "status") }),
      },
    );
  };
  const add = (
    <Button onClick={() => setForm({ kind: "new" })}>
      <Plus size={16} aria-hidden="true" />
      {t("templates.new")}
    </Button>
  );

  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap)">
      <PageHeader title={t("templates.title")} description={t("templates.hint")} className="mb-0" actions={add} />
      <div
        role="radiogroup"
        aria-label={t("templates.filter")}
        className="flex w-fit gap-1 rounded-control bg-sunken p-1"
      >
        {(["active", "archived"] as const).map((s) => (
          <button
            key={s}
            type="button"
            role="radio"
            aria-checked={status === s}
            onClick={() => setStatus(s)}
            className={cn(
              "h-8 rounded-inner px-3 text-sm transition-colors duration-(--dur-fast) focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none",
              status === s ? "bg-surface font-medium text-fg shadow-sm" : "text-fg-2 hover:text-fg",
            )}
          >
            {t(`templates.filter.${s}`)}
          </button>
        ))}
      </div>
      {notice ? <Notice kind={notice.kind} message={{ key: notice.key }} /> : null}
      {list.isPending ? (
        <Loading />
      ) : list.isError ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("templates.error")}
          action={
            <Button variant="outline" onClick={() => void list.refetch()}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : items.length === 0 ? (
        <EmptyState
          icon={LayoutTemplate}
          title={t(status === "active" ? "templates.empty.title" : "templates.emptyArchived.title")}
          hint={t(status === "active" ? "templates.empty.hint" : "templates.emptyArchived.hint")}
          action={status === "active" ? add : undefined}
        />
      ) : (
        <ul className="grid gap-(--gap) sm:grid-cols-2 xl:grid-cols-3">
          {items.map((tpl) => (
            <TemplateCard
              key={tpl.template_id ?? tpl.name}
              tpl={tpl}
              busy={change.isPending}
              onEdit={() => setForm({ kind: "edit", tpl })}
              onCopy={() => setForm({ kind: "copy", tpl })}
              onStatus={() =>
                tpl.status === "archived"
                  ? setState(tpl, "active")
                  : (opener.remember(), setAsking({ open: true, tpl }))
              }
            />
          ))}
        </ul>
      )}
      {form ? (
        <TemplateForm
          mode={form}
          onDone={(saved) => {
            setForm(null);
            if (saved) setNotice({ kind: "ok", key: saved === "saved" ? "templates.saved" : "templates.created" });
          }}
        />
      ) : null}
      <AlertDialog open={asking.open} onOpenChange={(o) => !o && setAsking((a) => ({ ...a, open: false }))}>
        <AlertDialogContent onCloseAutoFocus={opener.restore}>
          <AlertDialogHeader>
            <AlertDialogTitle>{t("templates.archiveTitle", { name: asking.tpl?.name ?? "" })}</AlertDialogTitle>
            <AlertDialogDescription>{t("templates.archiveBody")}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{t("templates.keep")}</AlertDialogCancel>
            <AlertDialogAction onClick={() => asking.tpl && setState(asking.tpl, "archived")}>
              {t("templates.archiveConfirm")}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </section>
  );
}
