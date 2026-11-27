// Recorrido de páginas del selector de persona de Auditoría (FE-91): debe cubrir todas las personas, no solo la primera página.
import { describe, expect, it, vi } from "vitest";
import { collectPages } from "./api";

describe("collectPages", () => {
  it("sigue el cursor hasta la última página y conserva el orden", async () => {
    const paginas: Record<string, { items: number[]; next_cursor: string | null }> = {
      inicio: { items: [1, 2], next_cursor: "b" },
      b: { items: [3, 4], next_cursor: "c" },
      c: { items: [5], next_cursor: null },
    };
    const pedir = vi.fn(async (cursor?: string) => paginas[cursor ?? "inicio"]!);
    expect(await collectPages(pedir)).toEqual([1, 2, 3, 4, 5]);
    expect(pedir.mock.calls.map((c) => c[0])).toEqual([undefined, "b", "c"]);
  });
  it("con una sola página no pide más", async () => {
    const pedir = vi.fn(async () => ({ items: ["a"], next_cursor: null }));
    expect(await collectPages(pedir)).toEqual(["a"]);
    expect(pedir).toHaveBeenCalledTimes(1);
  });
  it("corta en el tope de seguridad si el cursor no termina", async () => {
    const pedir = vi.fn(async () => ({ items: [0], next_cursor: "x" }));
    expect(await collectPages(pedir, 3)).toHaveLength(3);
  });
});
