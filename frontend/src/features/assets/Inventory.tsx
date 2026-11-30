// Inventario de un espacio: filtros, tabla, resumen y, desde `xl`, la ficha del activo al lado (FE-26, SPEC-030).
// Base: `UsersTable` y `DetailSheet` del prototipo; la estructura sigue la de lista y detalle del producto (DLT-029).
import { Package, SearchX } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { SPACE_PARAM } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t } from "../../i18n";
import { MasterDetail, useDefaultDetail } from "../comms/MasterDetail";
import { AssetFilterBar } from "./AssetFilterBar";
import { AssetList } from "./AssetList";
import { AssetPanel } from "./AssetPanel";
import { AssetMatrix, Locations, MissingData, OpenAssetTasks, RecentChanges } from "./AssetSummary";
import { useAssets } from "./hooks";
import { Failed, Loading } from "./ListStates";
import { filterAssets, type AssetFilters } from "./model";
import { focusOpener } from "./useReturnFocus";

const NO_FILTERS: AssetFilters = { text: "" };

interface Props {
  space: SpaceSummary;
  spaces: readonly SpaceSummary[];
  assetId: string | null;
  change: (changes: Record<string, string | null>) => void;
  onNew: () => void;
}

function useSelection({ space, assetId, change }: Props, filters: AssetFilters, first: string | undefined) {
  const scope = `${space.space_id}|${filters.status ?? ""}|${filters.kind ?? ""}`;
  const { wide, shown, dismiss } = useDefaultDetail(assetId, first, scope);
  // Objeto nuevo en cada petición: así el panel toma el foco también al volver a pedir el mismo activo.
  const [asked, setAsked] = useState<{ id: string } | null>(null);
  return {
    shown: wide ? shown : null,
    selected: wide ? shown : assetId,
    focus: asked?.id === shown ? asked : null,
    open: (asset: string) => {
      setAsked({ id: asset });
      change({ asset });
    },
    close: () => {
      const last = shown;
      dismiss();
      setAsked(null);
      change({ asset: null });
      if (last) setTimeout(() => focusOpener(last));
    },
    forget: () => setAsked(null),
  };
}

function Results({
  total,
  shown,
  selected,
  onOpen,
  onClear,
}: {
  total: number;
  shown: ReturnType<typeof filterAssets>;
  selected: string | null;
  onOpen: (assetId: string) => void;
  onClear: () => void;
}) {
  return (
    <>
      <p role="status" className="num text-xs text-fg-2">
        {t(total === 1 ? "assets.countOne" : "assets.count", { shown: shown.length, total })}
      </p>
      {shown.length === 0 ? (
        <EmptyState
          icon={SearchX}
          title={t("assets.emptyFiltered.title")}
          hint={t("assets.emptyFiltered.hint")}
          action={
            <Button variant="outline" onClick={onClear}>
              {t("assets.clear")}
            </Button>
          }
        />
      ) : (
        <AssetList assets={shown} selected={selected} onOpen={onOpen} />
      )}
    </>
  );
}

export function Inventory(props: Props) {
  const { space, spaces, change, onNew } = props;
  const query = useAssets(space.space_id);
  const [filters, setFilters] = useState(NO_FILTERS);
  const all = query.data ?? [];
  const shown = filterAssets(all, filters);
  const view = useSelection(props, filters, shown[0]?.asset_id);
  const refine = (next: AssetFilters) => {
    view.forget();
    setFilters(next);
  };
  if (query.isError && !query.data) return <Failed onRetry={() => void query.refetch()} />;
  const some = all.length > 0;
  return (
    <>
      <AssetFilterBar
        spaces={spaces}
        slug={space.slug}
        assets={all}
        filters={filters}
        onSpace={(slug) => change({ [SPACE_PARAM]: slug, at: null, asset: null })}
        onFilters={(c) => refine({ ...filters, ...c })}
      />
      <MasterDetail
        fit
        columns="xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
        list={
          query.isPending ? (
            <Loading />
          ) : !some ? (
            <EmptyState
              icon={Package}
              title={t("assets.empty.title")}
              hint={t("assets.empty.hint")}
              action={<Button onClick={onNew}>{t("assets.new")}</Button>}
            />
          ) : (
            <>
              <Results
                total={all.length}
                shown={shown}
                selected={view.selected}
                onOpen={view.open}
                onClear={() => refine(NO_FILTERS)}
              />
              <OpenAssetTasks spaceId={space.space_id} spaceSlug={space.slug} assets={all} onOpen={view.open} />
              <AssetMatrix assets={all} />
              <Locations assets={all} />
            </>
          )
        }
        detailKey={view.shown ?? undefined}
        detail={
          view.shown ? (
            <AssetPanel
              spaceId={space.space_id}
              spaceName={space.name}
              spaceSlug={space.slug}
              assetId={view.shown}
              focus={view.focus}
              onClose={view.close}
            />
          ) : null
        }
        pick={shown.length ? { icon: Package, title: t("assets.panel.pick"), hint: t("assets.panel.pickHint") } : null}
        aside={
          some ? (
            <>
              <RecentChanges assets={all} onOpen={view.open} />
              <MissingData assets={all} />
            </>
          ) : null
        }
      />
    </>
  );
}
