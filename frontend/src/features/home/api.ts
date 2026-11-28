// Lecturas y escrituras del inicio con los tipos generados de contracts/openapi: avisos vigentes y favoritos (FE-99, FE-28).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { components } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";
import { catalogClass } from "../../api/queries";
import { listMine } from "../bookings/api";

type Schemas = components["schemas"];
export type MyNotice = Schemas["MyNoticeList"]["items"][number];
export type Favorite = Schemas["FavoriteSpaceList"]["items"][number];

export const MAX_FAVORITES = 6;
const FAVORITES = "/api/v1/me/favorite-spaces";

const listMyNotices = (o?: GetOptions) =>
  getJson<Schemas["MyNoticeList"]>(withQuery("/api/v1/me/notices", { limit: 20 }), o);
const getFavorites = (o?: GetOptions) => getJson<Schemas["FavoriteSpaceList"]>(FAVORITES, o);
const putFavorites = (spaceIds: string[]) =>
  sendJson<Schemas["FavoriteSpaceList"]>("PUT", FAVORITES, { space_ids: spaceIds });

export const useMyNotices = () =>
  useQuery({ queryKey: ["home", "notices"], queryFn: ({ signal }) => listMyNotices({ signal }), staleTime: 60_000 });

export const useFavorites = () =>
  useQuery({ queryKey: ["home", "favorites"], queryFn: ({ signal }) => getFavorites({ signal }), ...catalogClass });

export function useSaveFavorites() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: putFavorites,
    onSuccess: (lista) => qc.setQueryData(["home", "favorites"], lista),
  });
}

export const useMyReservations = () =>
  useQuery({
    queryKey: ["home", "reservations"],
    queryFn: ({ signal }) => listMine(new Date().toISOString(), { signal }),
    staleTime: 30_000,
  });
