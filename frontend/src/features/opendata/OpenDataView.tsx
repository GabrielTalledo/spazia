// Vista «Datos abiertos» (/admin/open-data): conjuntos agregados, su publicación y descarga (FE-90).
// Base: la lista con panel lateral de Comunicaciones; el prototipo no publicaba datos abiertos (DLT-029).
import { Database, MousePointerClick, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { registerMessages, t } from "../../i18n";
import { commsMessages } from "../../i18n/es/comms";
import { MasterDetail } from "../comms/MasterDetail";
import { Box, Rows } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { useDatasets } from "./api";
import { DatasetForm } from "./DatasetForm";
import { DatasetList } from "./DatasetList";
import { PublicAccess } from "./PublicAccess";

registerMessages(commsMessages);

function ListBody({
  list,
  selected,
  onOpen,
}: {
  list: ReturnType<typeof useDatasets>;
  selected?: string;
  onOpen: (datasetId: string) => void;
}) {
  if (list.status === "pending") return <Rows />;
  if (list.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("od.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void list.refetch()}>{t("state.retry")}</Button>}
      />
    );
  if (!list.data.length) return <EmptyState icon={Database} title={t("od.empty")} hint={t("od.emptyHint")} />;
  return <DatasetList items={list.data} selected={selected} onOpen={onOpen} />;
}

export default function OpenDataView() {
  const list = useDatasets();
  const [open, setOpen] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const current = list.data?.find((d) => d.dataset_id === open) ?? null;
  const show = (next: string | null) => {
    setOpen(next);
    setDone(null);
  };

  return (
    <section className="flex min-w-0 flex-col pb-(--gap) lg:min-h-full">
      <PageHeader title={t("od.title")} description={t("od.hint")} />
      <MasterDetail
        list={
          <Box
            title={t("od.list")}
            aside={
              <Button onClick={() => show("new")}>
                <Plus size={14} aria-hidden="true" />
                {t("od.new")}
              </Button>
            }
          >
            <Toast text={done} collapse />
            <ListBody list={list} selected={current?.dataset_id} onOpen={show} />
          </Box>
        }
        detailKey={open ?? undefined}
        detail={
          current || open === "new" ? (
            <>
              {current?.status === "published" ? <PublicAccess dataset={current} /> : null}
              <DatasetForm
                key={current?.status}
                dataset={current}
                onClose={() => show(null)}
                onDone={(text) => {
                  show(null);
                  setDone(text);
                }}
              />
            </>
          ) : null
        }
        pick={list.data?.length ? { icon: MousePointerClick, title: t("od.pick"), hint: t("od.pickHint") } : null}
      />
    </section>
  );
}
