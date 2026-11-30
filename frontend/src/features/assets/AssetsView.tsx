// Vista `/ops/assets`: inventario por espacio con filtros, resumen, alta y ficha enlazable por parámetro (FE-26,
// SPEC-030).
// Base: `UsersTable` y `DetailSheet` del prototipo; la estructura sigue la del tablero de tareas.
import { MapPinOff, Plus } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { useMediaQuery } from "../../app/useMediaQuery";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { registerMessages, t } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import { boardMessages } from "../../i18n/es/board";
import { Notice } from "../bookings/parts";
import { AssetForm } from "./AssetForm";
import { AssetSheet } from "./AssetSheet";
import { useCreateAsset } from "./hooks";
import { Inventory } from "./Inventory";
import { Failed, Loading } from "./ListStates";
import { bodyOf, draftOf } from "./model";
import { useReturnFocus } from "./useReturnFocus";

registerMessages(assetsMessages);
registerMessages(boardMessages);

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

export default function AssetsView() {
  const params = useAssetParams();
  const { espacios, status, refetch, space, assetId, change } = params;
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState(false);
  const wide = useMediaQuery("(min-width: 80rem)");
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
        <Inventory key={space.space_id} space={space} spaces={espacios} assetId={assetId} change={change} onNew={add} />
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
      {assetId && space && !wide ? (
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
