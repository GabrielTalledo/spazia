// Un espacio archivado no se puede elegir, pero sus registros anteriores conservan su nombre (INV-05 intacta).
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, describe, expect, it, vi } from "vitest";
import { keys } from "../api/queries";
import { useSpaces } from "./useSpaces";

vi.mock("./useSession", () => ({ useMe: () => ({ role: "operator", space_ids: ["a", "b"] }) }));

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

const space = (space_id: string, name: string, status: string) => ({
  space_id,
  name,
  slug: space_id,
  kind: "court",
  status,
});

afterEach(() => vi.unstubAllGlobals());

describe("espacios del actor", () => {
  it("ofrece los vigentes y nombra también los archivados, siempre dentro de los asignados", () => {
    globalThis.IS_REACT_ACT_ENVIRONMENT = true;
    vi.stubGlobal("fetch", () => new Promise(() => undefined));
    const client = new QueryClient();
    client.setQueryData(keys.spaces, [
      space("a", "Cancha Norte", "active"),
      space("b", "Losa antigua", "archived"),
      space("c", "Parque ajeno", "archived"),
    ]);
    let seen: ReturnType<typeof useSpaces> | undefined;
    function Probe() {
      seen = useSpaces();
      return null;
    }
    const root = createRoot(document.createElement("div"));
    act(() =>
      root.render(
        <QueryClientProvider client={client}>
          <Probe />
        </QueryClientProvider>,
      ),
    );
    expect(seen?.espacios.map((s) => s.name)).toEqual(["Cancha Norte"]);
    expect(seen?.todos.map((s) => s.name)).toEqual(["Cancha Norte", "Losa antigua"]);
    act(() => root.unmount());
  });
});
