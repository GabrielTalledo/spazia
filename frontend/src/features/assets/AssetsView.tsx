// Vista `/ops/assets`: inventario por espacio con filtros, alta y ficha enlazable por parámetro (FE-26, SPEC-030).
// Base: `UsersTable` y `DetailSheet` del prototipo; la estructura sigue la del tablero de tareas.
import { MapPinOff, Package, Plus, SearchX, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import { Notice } from "../bookings/parts";
import { AssetFilterBar } from "./AssetFilterBar";
import { AssetForm } from "./AssetForm";
import { AssetList } from "./AssetList";
import { AssetSheet } from "./AssetSheet";
import { useAssets, useCreateAsset } from "./hooks";
import { bodyOf, draftOf, filterAssets, type AssetFilters } from "./model";
import { useReturnFocus } from "./useReturnFocus";

registerMessages(assetsMessages);

/** Espacio e identificador de ficha viven en la dirección; `at` trae el espacio de un enlace desde una tarea. */
function useAssetParams() {
  const [params, setParams] = useSearchParams();
  const { espacios, status, refetch } = useSpaces();
  const space =
    espacios.find((e) => e.space_id === params.get("at")) ??
    espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ??
    espacios[0];
  const change = (changes: Record<string, string | null>) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p);
        for (const [k, v] of Object.entries(changes)) {
          if (v === null) next.delete(k);
          else next.set(k, v);
        }
        return next;
      },
      { replace: true },
    );
  return { espacios, status, refetch, space, assetId: params.get("asset"), change };
}

function NewAsset({
  spaceId,
  spaceName,
  onDone,
}: {
  spaceId: string;
  spaceName: string;
  onDone: (ok: boolean) => void;
}) {
  const create = useCreateAsset(spaceId);
  const returnFocus = useReturnFocus();
  return (
    <Sheet open onOpenChange={(o) => !o && onDone(false)}>
      <SheetContent className="w-[min(96vw,32rem)]" onCloseAutoFocus={returnFocus}>
        <SheetHeader>
          <SheetTitle>{t("assets.form.newTitle")}</SheetTitle>
          <SheetDescription>{t("assets.sheet.description", { space: spaceName })}</SheetDescription>
        </SheetHeader>
        <div className="p-(--pad-card)">
          <AssetForm
            creating
            initial={draftOf()}
            busy={create.isPending}
            error={create.error}
            onCancel={() => onDone(false)}
            onSubmit={(d) => create.mutate({ ...bodyOf(d), status: "active" }, { onSuccess: () => onDone(true) })}
          />
        </div>
      </SheetContent>
    </Sheet>
  );
}

function Loading() {
  return (
    <div aria-hidden="true" className="grid gap-2">
      <Skeleton className="h-10" />
      <Skeleton className="h-10" />
      <Skeleton className="h-10" />
    </div>
  );
}

function Failed({ onRetry }: { onRetry: () => void }) {
  return (
    <EmptyState
      icon={TriangleAlert}
      title={t("assets.error.title")}
      action={
        <Button variant="outline" onClick={onRetry}>
          {t("state.retry")}
        </Button>
      }
    />
  );
}

const NO_FILTERS: AssetFilters = { text: "" };

function Inventory({ params, onNew }: { params: ReturnType<typeof useAssetParams>; onNew: () => void }) {
  const { espacios, space, change } = params;
  const query = useAssets(space?.space_id);
  const [filters, setFilters] = useState(NO_FILTERS);
  const all = query.data ?? [];
  const shown = filterAssets(all, filters);
  if (query.isError && !query.data) return <Failed onRetry={() => void query.refetch()} />;
  return (
    <>
      <AssetFilterBar
        spaces={espacios}
        slug={space?.slug ?? ""}
        assets={all}
        filters={filters}
        onSpace={(slug) => change({ [SPACE_PARAM]: slug, at: null, asset: null })}
        onFilters={(c) => setFilters((f) => ({ ...f, ...c }))}
      />
      {query.isPending ? (
        <Loading />
      ) : all.length === 0 ? (
        <EmptyState
          icon={Package}
          title={t("assets.empty.title")}
          hint={t("assets.empty.hint")}
          action={<Button onClick={onNew}>{t("assets.new")}</Button>}
        />
      ) : (
        <>
          <p role="status" className="num text-xs text-fg-2">
            {t(all.length === 1 ? "assets.countOne" : "assets.count", { shown: shown.length, total: all.length })}
          </p>
          {shown.length === 0 ? (
            <EmptyState
              icon={SearchX}
              title={t("assets.emptyFiltered.title")}
              hint={t("assets.emptyFiltered.hint")}
              action={
                <Button variant="outline" onClick={() => setFilters(NO_FILTERS)}>
                  {t("assets.clear")}
                </Button>
              }
            />
          ) : (
            <AssetList assets={shown} onOpen={(asset) => change({ asset })} />
          )}
        </>
      )}
    </>
  );
}

export default function AssetsView() {
  const params = useAssetParams();
  const { espacios, status, refetch, space, assetId, change } = params;
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState(false);
  const add = () => {
    setCreated(false);
    setCreating(true);
  };
  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap)">
      <PageHeader
        title={t("assets.title")}
        description={t("assets.hint")}
        className="mb-0"
        actions={
          <Button disabled={!space} onClick={add}>
            <Plus size={16} aria-hidden="true" />
            {t("assets.new")}
          </Button>
        }
      />
      {created ? <Notice kind="ok" message={{ key: "assets.form.created" }} /> : null}
      {space ? (
        <Inventory key={space.space_id} params={params} onNew={add} />
      ) : status === "pending" ? (
        <Loading />
      ) : status === "error" && espacios.length === 0 ? (
        <Failed onRetry={() => void refetch()} />
      ) : (
        <EmptyState icon={MapPinOff} title={t("assets.noSpaces.title")} hint={t("assets.noSpaces.hint")} />
      )}
      {creating && space ? (
        <NewAsset
          spaceId={space.space_id}
          spaceName={space.name}
          onDone={(ok) => {
            setCreating(false);
            setCreated(ok);
          }}
        />
      ) : null}
      {assetId && space ? (
        <AssetSheet
          key={assetId}
          spaceId={space.space_id}
          spaceName={space.name}
          spaceSlug={space.slug}
          assetId={assetId}
          onClose={() => change({ asset: null })}
        />
      ) : null}
    </section>
  );
}
