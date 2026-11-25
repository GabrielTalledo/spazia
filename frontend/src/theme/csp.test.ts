// Deriva del hash de la CSP (SPEC-003 §2.6, R35): el hash versionado debe ser el del guion previo al pintado que se inserta.
import { describe, expect, it } from "vitest";
import { checkHtml, declaredHashes, hashSource, prepaintSource, readPolicy, serialize } from "../../csp/policy.mjs";

const politica = readPolicy();

describe("política de seguridad de contenido", () => {
  it("el hash de script-src es el del guion previo al pintado (si falla: npm run csp:hash)", () => {
    expect(declaredHashes(politica)).toEqual([hashSource(prepaintSource())]);
  });

  it("declara las directivas de SPEC-003 §2.6 en su orden y sin 'unsafe-inline' ni comodines", () => {
    const hash = hashSource(prepaintSource());
    expect(serialize(politica)).toBe(
      `default-src 'self'; script-src 'self' ${hash}; style-src 'self'; img-src 'self' data: blob:; connect-src 'self'; ` +
        "font-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'",
    );
    expect(serialize(politica)).not.toMatch(/unsafe-inline|unsafe-eval|\*/);
  });

  it("la comprobación de la construcción acepta el guion insertado y rechaza uno distinto nombrando su hash", () => {
    const guion = prepaintSource();
    expect(
      checkHtml(`<head><script>${guion}</script><script type="module" src="/a.js"></script></head>`, politica),
    ).toEqual([]);
    const fallas = checkHtml(`<script>${guion};</script>`, politica);
    expect(fallas).toHaveLength(1);
    expect(fallas[0]).toContain(hashSource(`${guion};`));
    expect(fallas[0]).toContain("npm run csp:hash");
  });

  it("los finales de línea CRLF no cambian el contenido insertado", () => {
    expect(prepaintSource()).not.toContain("\r");
  });
});
