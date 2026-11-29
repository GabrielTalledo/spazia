// Lista de rutas para las pruebas e2e, que corren en Node: allí no existe `import.meta.glob`, así que los registros de F5 se
// descubren en disco con el mismo patrón que `src/app/f5Routes.ts` (`features/*/f5Routes.ts`, lista `f5Routes`).
import { existsSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { F5_DECLARED, applyRegistrations, type F5Registration } from "../src/app/f5Declared";
import { composeRoutes, type AppRoute } from "../src/app/routeList";

export async function registrosDeF5(carpeta = join(process.cwd(), "src", "features")): Promise<F5Registration[]> {
  const archivos = readdirSync(carpeta)
    .sort()
    .map((f) => join(carpeta, f, "f5Routes.ts"))
    .filter((a) => existsSync(a));
  const modulos = await Promise.all(
    archivos.map((a) => import(pathToFileURL(a).href) as Promise<{ f5Routes: readonly F5Registration[] }>),
  );
  return modulos.flatMap((m) => m.f5Routes);
}

export async function rutasDeLaInterfaz(): Promise<AppRoute[]> {
  return composeRoutes(applyRegistrations(F5_DECLARED, await registrosDeF5()).routes);
}
