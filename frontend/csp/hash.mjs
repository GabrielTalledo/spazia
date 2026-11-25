// npm run csp:hash (SPEC-003 R35): recalcula el hash del guion previo al pintado y lo escribe en la política versionada.
// La construcción no reescribe archivos: falla si el hash no coincide y remite a este comando. Se formatea con Prettier.
import { readFileSync, writeFileSync } from "node:fs";
import { format, resolveConfig } from "prettier";
import { POLICY_PATH, updatePolicyHash } from "./policy.mjs";

const hash = updatePolicyHash();
const ruta = POLICY_PATH;
writeFileSync(ruta, await format(readFileSync(ruta, "utf8"), { ...(await resolveConfig(ruta)), filepath: ruta }));
console.log(`script-src actualizado con ${hash}`);
