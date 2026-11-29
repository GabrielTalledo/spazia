// Listas paginadas por cursor de boletines, envíos, aprobaciones y encuestas (FE-31, FE-34, FE-38).
import { useInfiniteQuery } from "@tanstack/react-query";
import { getJson, withQuery } from "../../api/http";

interface Page<T> {
  items: T[];
  next_cursor?: string | null;
}

export function usePages<T>(key: readonly unknown[], url: string, params: Record<string, string> = {}) {
  const query = useInfiniteQuery({
    queryKey: [...key, params],
    queryFn: ({ pageParam, signal }) =>
      getJson<Page<T>>(withQuery(url, { ...params, cursor: pageParam || undefined }), { signal }),
    initialPageParam: "",
    getNextPageParam: (last) => last.next_cursor || undefined,
    staleTime: 30_000,
  });
  return { ...query, items: query.data?.pages.flatMap((p) => p.items) ?? [] };
}
