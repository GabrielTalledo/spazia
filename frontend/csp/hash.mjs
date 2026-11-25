// npm run csp:hash (SPEC-003 R35): recalcula el hash del guion previo al pintado y lo escribe en la política versionada.
// La construcción no reescribe archivos: falla si el hash no coincide y remite a este comando. Se formatea con Prettier.
import { writeFileSync } from "node:fs";
import { format, resolveConfig } from "prettier";
import { POLICY_PATH, updatePolicyHash } from "./policy.mjs";

const { hash, policy } = updatePolicyHash();
const opciones = { ...(await resolveConfig(POLICY_PATH)), filepath: POLICY_PATH };
writeFileSync(POLICY_PATH, await format(JSON.stringify(policy, null, 2), opciones));
console.log(`script-src actualizado con ${hash}`);
