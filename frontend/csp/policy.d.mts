// Tipos de csp/policy.mjs para vite.config.ts y las pruebas (SPEC-003 §2.6, R35).
export interface Directive {
  name: string;
  sources: string[];
}
export interface Policy {
  description: string;
  open_questions: string[];
  directives: Directive[];
}
export const POLICY_PATH: string;
export const PREPAINT_PATH: string;
export function readPolicy(ruta?: string): Policy;
export function prepaintSource(ruta?: string): string;
export function hashSource(texto: string): string;
export function declaredHashes(policy: Policy): string[];
export function serialize(policy: Policy): string;
export function inlineScripts(html: string): string[];
export function checkHtml(html: string, policy: Policy): string[];
export function updatePolicyHash(ruta?: string, rutaGuion?: string): string;
