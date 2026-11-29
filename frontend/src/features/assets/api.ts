// Inventario y ficha de activos de un espacio con los tipos generados de contracts/openapi (FE-26, SPEC-030 R1-R4).
import type { components } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Asset = Schemas["Asset"];
export type AssetPatch = Schemas["AssetPatch"];
export type AssetDetail = Schemas["AssetDetail"];
export type AssetKind = Asset["kind"];
export type AssetStatus = NonNullable<Asset["status"]>;
type Page = Schemas["AssetPage"];

/** Tope de páginas que se traen de una vez; un espacio recreativo no supera este inventario [SUPUESTO]. */
const PAGES = 10;

export const assetsUrl = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}/assets`;
const assetUrl = (spaceId: string, assetId: string) => `${assetsUrl(spaceId)}/${encodeURIComponent(assetId)}`;

export async function listAssets(spaceId: string, o?: GetOptions): Promise<Asset[]> {
  const all: Asset[] = [];
  let cursor: string | undefined;
  let pages = 0;
  do {
    const page = await getJson<Page>(withQuery(assetsUrl(spaceId), { cursor }), o);
    all.push(...page.items);
    cursor = page.next_cursor ?? undefined;
  } while (cursor && ++pages < PAGES);
  return all;
}

export const getAsset = (spaceId: string, assetId: string, o?: GetOptions) =>
  getJson<AssetDetail>(assetUrl(spaceId, assetId), o);
export const createAsset = (spaceId: string, body: Asset) => sendJson<Asset>("POST", assetsUrl(spaceId), body);
export const patchAsset = (spaceId: string, assetId: string, body: AssetPatch) =>
  sendJson<Asset>("PATCH", assetUrl(spaceId, assetId), body);
