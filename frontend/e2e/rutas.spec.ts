// El descubrimiento en Node de los registros de F5 debe leer las carpetas igual que la aplicación.
import { expect, test } from "@playwright/test";
import { join } from "node:path";
import { F5_DECLARED, applyRegistrations } from "../src/app/f5Declared";
import { composeRoutes, menuIn } from "../src/app/routeList";
import { registrosDeF5, rutasDeLaInterfaz } from "./rutas";

test("un registro de una carpeta activa su ruta en la lista que usan las pruebas", async () => {
  const registros = await registrosDeF5(join(process.cwd(), "e2e", "fixtures", "features"));
  expect(registros.map((r) => r.path)).toEqual(["/ops/board"]);
  const rutas = composeRoutes(applyRegistrations(F5_DECLARED, registros).routes);
  expect(menuIn("admin", rutas).map((r) => r.path)).toContain("/ops/board");
});

test("la lista de rutas se compone en Node con todas las declaradas de F5", async () => {
  const caminos = (await rutasDeLaInterfaz()).map((r) => r.path);
  for (const { route } of F5_DECLARED) expect(caminos).toContain(route.path);
});
