// Genera src/api/schema.d.ts desde contracts/openapi (X-26: tipos del contrato, sin datos incrustados).
// openapi-typescript necesita la API de TypeScript 5; TypeScript 7 no la expone, así que corre bajo demanda con npx.
// Los esquemas externos del nodo (../schemas/*.json) no los usa la web: se sustituyen por un objeto genérico.
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const raiz = fileURLToPath(new URL("..", import.meta.url));
const origen = join(raiz, "..", "contracts", "openapi", "spazia-api.openapi.yaml");
const texto = readFileSync(origen, "utf8").replace(/\$ref: \.\.\/schemas\/\S+/g, "type: object");
const temporal = join(mkdtempSync(join(tmpdir(), "spazia-api-")), "api.yaml");
writeFileSync(temporal, texto);
const salida = join(raiz, "src", "api", "schema.d.ts");
execFileSync(
  "npx",
  ["--yes", "-p", "typescript@5.9.3", "-p", "openapi-typescript@7.13.0", "openapi-typescript", temporal, "-o", salida],
  { stdio: "inherit", shell: process.platform === "win32" },
);
