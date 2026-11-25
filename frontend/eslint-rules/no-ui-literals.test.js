// Prueba de la regla no-ui-literals con RuleTester (FE-96, C7): falla con archivo y línea ante literales, pasa con t('…').
import { RuleTester } from "eslint";
import { afterAll, describe, it } from "vitest";
import oxc from "./oxc-parser.js";
import rule from "./no-ui-literals.js";

RuleTester.describe = describe;
RuleTester.it = it;
RuleTester.itOnly = it;
RuleTester.afterAll = afterAll;

const jsx = { languageOptions: { parserOptions: { ecmaFeatures: { jsx: true } } } };
const tsx = { languageOptions: { parser: oxc } };

new RuleTester(jsx).run("no-ui-literals (JSX)", rule, {
  valid: [
    { code: "const a = <p>{t('panel.title')}</p>;" },
    { code: "const a = <button aria-label={t('shell.openMenu')} />;" },
    { code: "const a = <p>   </p>;" },
    { code: "const a = <p>{' '}</p>;" },
    { code: 'const a = <input type="text" className="x" />;' },
    { code: "const a = <p>Hola</p>;", filename: "/repo/frontend/src/i18n/ejemplo.jsx" },
  ],
  invalid: [
    { code: "const a = <p>Hola</p>;", errors: [{ messageId: "texto", line: 1, column: 14 }] },
    { code: "const a = (\n  <div>\n    <p>Hola</p>\n  </div>\n);", errors: [{ messageId: "texto", line: 3 }] },
    {
      code: 'const a = <button aria-label="Cerrar" />;',
      errors: [{ messageId: "atributo", data: { nombre: "aria-label" } }],
    },
    { code: 'const a = <input placeholder="Buscar" />;', errors: [{ messageId: "atributo" }] },
    { code: 'const a = <img alt="Logo" />;', errors: [{ messageId: "atributo" }] },
    { code: "const a = <a title={'Ayuda'}>{t('x')}</a>;", errors: [{ messageId: "atributo" }] },
    { code: "const a = <Campo label={`Nombre`} />;", errors: [{ messageId: "atributo" }] },
    { code: "const a = <p>{'Hola'}</p>;", errors: [{ messageId: "texto" }] },
  ],
});

new RuleTester(tsx).run("no-ui-literals (TSX con oxc)", rule, {
  valid: [{ code: "const a: string = t('x'); const b = <p>{a}</p>;", filename: "/repo/frontend/src/a.tsx" }],
  invalid: [
    {
      code: 'const n: number = 1;\nconst b = <p aria-label="Cerrar">Texto</p>;',
      filename: "/repo/frontend/src/a.tsx",
      errors: [
        { messageId: "atributo", line: 2 },
        { messageId: "texto", line: 2 },
      ],
    },
  ],
});
