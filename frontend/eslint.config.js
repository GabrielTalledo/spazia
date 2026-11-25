// ESLint 10 con la regla local no-ui-literals (FE-96) y las reglas de ganchos de React; el formato lo verifica Prettier.
// Los .ts y .tsx se analizan con oxc-parser, que no entrega tokens ni resuelve JSX: se usan reglas que no los necesitan; tsc cubre lo no usado.
import js from "@eslint/js";
import reactHooks from "eslint-plugin-react-hooks";
import globals from "globals";
import noUiLiterals from "./eslint-rules/no-ui-literals.js";
import oxc from "./eslint-rules/oxc-parser.js";

const spazia = { rules: { "no-ui-literals": noUiLiterals } };

export default [
  { ignores: ["dist/**", "node_modules/**", "src/api/schema.d.ts", "playwright-report/**", "test-results/**"] },
  { ...js.configs.recommended, files: ["**/*.{js,mjs}"] },
  {
    files: ["**/*.{js,mjs}"],
    languageOptions: { ecmaVersion: 2023, sourceType: "module", globals: { ...globals.node, ...globals.browser } },
  },
  {
    files: ["**/*.{ts,tsx}"],
    languageOptions: { parser: oxc, globals: { ...globals.browser } },
    plugins: { spazia, "react-hooks": reactHooks },
    rules: {
      ...reactHooks.configs.recommended.rules,
      "no-dupe-keys": "error",
      "no-duplicate-case": "error",
      "no-unreachable": "error",
      "no-debugger": "error",
      "no-var": "error",
      "prefer-const": "error",
      eqeqeq: "error",
      "spazia/no-ui-literals": "error",
    },
  },
  { files: ["e2e/**", "**/*.test.{ts,tsx,js,mjs}"], rules: { "spazia/no-ui-literals": "off" } },
];
