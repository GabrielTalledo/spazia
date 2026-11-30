// Alta y cambio de un conjunto de datos abiertos, con publicación y retiro confirmados (FE-90).
// Base: el editor de avisos; el `ReportBuilder` del MVP inspiró el orden «qué, de dónde, cuándo».
import { ShieldCheck } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { focusFirstInvalid } from "../comms/focusInvalid";
import type { Errors } from "../comms/model";
import { ConfirmDialog } from "../comms/ConfirmDialog";
import { Box } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { datasetFailure, useDatasetWrite, type DatasetWrite } from "./api";
import { ContentFields } from "./ContentFields";
import { DescribeFields } from "./DescribeFields";
import { datasetCreate, datasetDraft, datasetPatch, validateDataset, type Dataset, type DatasetDraft } from "./model";

type Change = "published" | "withdrawn";
const CONFIRM: Record<Change, { title: Key; hint: Key; action: Key; done: Key }> = {
  published: {
    title: "od.confirm.publish",
    hint: "od.confirm.publishHint",
    action: "od.form.publish",
    done: "od.done.published",
  },
  withdrawn: {
    title: "od.confirm.withdraw",
    hint: "od.confirm.withdrawHint",
    action: "od.form.withdraw",
    done: "od.done.withdrawn",
  },
};

function useDatasetForm(dataset: Dataset | null, onDone: (text: string) => void) {
  const [d, setD] = useState(() => datasetDraft(dataset));
  const [tried, setTried] = useState(false);
  const write = useDatasetWrite();
  const datasetId = dataset?.dataset_id ?? "";
  const run = (w: DatasetWrite, done: Key) => write.mutate(w, { onSuccess: () => onDone(t(done)) });
  return {
    d,
    errors: tried ? validateDataset(d) : ({} as Errors),
    write,
    set: (change: Partial<DatasetDraft>) => setD((x) => ({ ...x, ...change })),
    save: () => {
      setTried(true);
      if (Object.keys(validateDataset(d)).length) return;
      if (!dataset) return run({ action: "create", body: datasetCreate(d) }, "od.done.created");
      run({ action: "update", datasetId, body: datasetPatch(d) }, "od.done.saved");
    },
    change: (status: Change) => run({ action: "update", datasetId, body: { status } }, CONFIRM[status].done),
  };
}

export function DatasetForm({
  dataset,
  onClose,
  onDone,
}: {
  dataset: Dataset | null;
  onClose: () => void;
  onDone: (text: string) => void;
}) {
  const form = useDatasetForm(dataset, onDone);
  const [confirm, setConfirm] = useState<Change | null>(null);
  const status = dataset?.status ?? "draft";
  const withdrawn = status === "withdrawn";
  const next: Change | null = !dataset || withdrawn ? null : status === "draft" ? "published" : "withdrawn";
  const shared = { draft: form.d, errors: form.errors, onChange: form.set, isNew: !dataset };
  const asked = confirm ? CONFIRM[confirm] : null;

  return (
    <Box title={t(withdrawn ? "od.form.view" : dataset ? "od.form.edit" : "od.form.new")}>
      <form
        noValidate
        className="grid gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          form.save();
          focusFirstInvalid(e.currentTarget);
        }}
      >
        <fieldset disabled={withdrawn} className="grid min-w-0 gap-3">
          <DescribeFields {...shared} />
          <ContentFields {...shared} />
        </fieldset>
        <div className="grid gap-1 rounded-control bg-accent-soft px-2 py-1.5 text-sm text-fg">
          <p className="flex items-start gap-1.5">
            <ShieldCheck size={14} aria-hidden="true" className="mt-0.5 shrink-0 text-accent" />
            {t("od.form.protect")}
          </p>
          <p className="text-xs text-fg-2">{t("od.form.license")}</p>
        </div>
        <Toast text={form.write.error ? t(datasetFailure(form.write.error)) : null} error collapse />
        <div className="flex flex-wrap justify-end gap-2">
          <Button type="button" variant="ghost" onClick={onClose}>
            {t("od.form.close")}
          </Button>
          {next ? (
            <Button
              type="button"
              variant="outline"
              className={next === "withdrawn" ? "border-critical text-critical-fg! hover:bg-critical-bg!" : undefined}
              disabled={form.write.isPending}
              onClick={() => setConfirm(next)}
            >
              {t(CONFIRM[next].action)}
            </Button>
          ) : null}
          {withdrawn ? null : (
            <Button type="submit" disabled={form.write.isPending}>
              {t(dataset ? "od.form.save" : "od.form.create")}
            </Button>
          )}
        </div>
      </form>
      <ConfirmDialog
        open={confirm !== null}
        heading={asked ? t(asked.title) : ""}
        detail={asked ? t(asked.hint) : ""}
        back={t("od.confirm.back")}
        action={asked ? t(asked.action) : ""}
        onClose={() => setConfirm(null)}
        onConfirm={() => confirm && form.change(confirm)}
      />
    </Box>
  );
}
