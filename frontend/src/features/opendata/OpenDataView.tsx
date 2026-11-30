// Vista «Datos abiertos» (/admin/open-data): conjuntos agregados, su publicación, cobertura y descarga (FE-90).
// Base: la lista con panel lateral de Comunicaciones; el prototipo no publicaba datos abiertos (DLT-029).
import { Database, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { registerMessages, t } from "../../i18n";
import { commsMessages } from "../../i18n/es/comms";
import { Segmented } from "../ai-admin/Segmented";
import { MasterDetail, useDefaultDetail } from "../comms/MasterDetail";
import { Box, Rows } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { useDatasets } from "./api";
import { DatasetForm } from "./DatasetForm";
import { DatasetList } from "./DatasetList";
import { FILTERS, filterDatasets, type Dataset, type DatasetFilter } from "./model";
import { Coverage, Periods, Publications, Variables } from "./Overview";
import { PublicAccess } from "./PublicAccess";

registerMessages(commsMessages);

function FilteredEmpty({ filter, onSee }: { filter: DatasetFilter; onSee: () => void }) {
  if (filter === "withdrawn")
    return <EmptyState icon={Database} title={t("od.filtered.noWithdrawn")} hint={t("od.filtered.noWithdrawnHint")} />;
  return (
    <EmptyState
      icon={Database}
      title={t("od.filtered.noCurrent")}
      hint={t("od.filtered.noCurrentHint")}
      action={<Button onClick={onSee}>{t("od.filtered.seeWithdrawn")}</Button>}
    />
  );
}

function ListBody({
  list,
  filter,
  selected,
  onOpen,
  onFilter,
}: {
  list: ReturnType<typeof useDatasets>;
  filter: DatasetFilter;
  selected?: string;
  onOpen: (datasetId: string) => void;
  onFilter: (next: DatasetFilter) => void;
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
  const shown = filterDatasets(list.data, filter);
  return (
    <>
      <Segmented
        label={t("od.filter.label")}
        value={filter}
        onChange={onFilter}
        options={FILTERS.map((value) => ({
          value,
          label: t(`od.filter.${value}`, { count: filterDatasets(list.data, value).length }),
        }))}
      />
      {shown.length ? (
        <DatasetList items={shown} selected={selected} onOpen={onOpen} />
      ) : (
        <FilteredEmpty filter={filter} onSee={() => onFilter("withdrawn")} />
      )}
    </>
  );
}

function useSelection(data: Dataset[]) {
  const [filter, setFilter] = useState<DatasetFilter>("current");
  const [open, setOpen] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const first = filterDatasets(data, filter)[0]?.dataset_id;
  const { wide, shown, dismiss } = useDefaultDetail(open, first, filter);
  const show = (next: string | null) => {
    setOpen(next);
    setDone(null);
  };
  const close = () => {
    dismiss();
    show(null);
  };
  return {
    filter,
    done,
    wide,
    shown,
    show,
    close,
    finish: (text: string) => {
      close();
      setDone(text);
    },
    changeFilter: (next: DatasetFilter) => {
      setFilter(next);
      show(null);
    },
    create: () => {
      if (filter === "withdrawn") setFilter("current");
      show("new");
    },
  };
}

export default function OpenDataView() {
  const list = useDatasets();
  const data = list.data ?? [];
  const view = useSelection(data);
  const current = data.find((d) => d.dataset_id === view.shown) ?? null;
  const access = current?.status === "published" ? <PublicAccess key={current.dataset_id} dataset={current} /> : null;
  const some = filterDatasets(data, view.filter).length > 0;

  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap)">
      <PageHeader title={t("od.title")} description={t("od.hint")} />
      <MasterDetail
        fit
        columns="xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
        list={
          <>
            <Box
              title={t("od.list")}
              aside={
                <Button onClick={view.create}>
                  <Plus size={14} aria-hidden="true" />
                  {t("od.new")}
                </Button>
              }
            >
              <Toast text={view.done} collapse />
              <ListBody
                list={list}
                filter={view.filter}
                selected={current?.dataset_id}
                onOpen={view.show}
                onFilter={view.changeFilter}
              />
            </Box>
            {view.wide ? access : null}
            {data.length ? (
              <>
                <Coverage datasets={data} />
                {some ? <Periods datasets={filterDatasets(data, view.filter)} /> : null}
                <Variables datasets={data} />
              </>
            ) : null}
          </>
        }
        detailKey={view.shown ?? undefined}
        detail={
          current || view.shown === "new" ? (
            <>
              {view.wide ? null : access}
              <DatasetForm
                key={`${view.shown}-${current?.status}`}
                dataset={current}
                onClose={view.close}
                onDone={view.finish}
              />
            </>
          ) : null
        }
        aside={data.some((d) => d.status === "published") ? <Publications datasets={data} onOpen={view.show} /> : null}
        pick={some ? { icon: Database, title: t("od.pick"), hint: t("od.pickHint") } : null}
      />
    </section>
  );
}
