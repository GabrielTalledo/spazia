// Pruebas de la identidad en la web: color estable del avatar (FE-107), ida y vuelta de preferencias (DLT-021) y retorno del ingreso.
import { describe, expect, it } from "vitest";
import { PRESETS } from "../../theme/prefs";
import { loginUrl, secretOf } from "./api";
import { avatarColor, initials, stableHash } from "./Avatar";
import { fromValues, toValues } from "./preferencesSync";

describe("avatar", () => {
  it("da el mismo color para el mismo identificador y reparte entre los diez tonos", () => {
    expect(avatarColor("persona-1")).toBe(avatarColor("persona-1"));
    expect(stableHash("")).toBe(0x811c9dc5);
    const tonos = new Set(Array.from({ length: 200 }, (_, i) => avatarColor(`p-${i}`)));
    expect(tonos.size).toBe(10);
  });
  it("toma dos iniciales del nombre o del correo", () => {
    expect(initials("Ana Quispe Rojas")).toBe("AR");
    expect(initials("ana@pucp.edu.pe")).toBe("AP");
    expect(initials("  ")).toBe("?");
  });
});

describe("preferencias del perfil", () => {
  it("se conservan al ir al perfil y volver", () => {
    for (const p of Object.values(PRESETS)) expect(fromValues(toValues(p))).toEqual(p);
  });
  it("descartan campo por campo lo que no reconoce", () => {
    const v = { ...toValues(PRESETS.classic), accent: "fucsia" } as unknown as Parameters<typeof fromValues>[0];
    expect(fromValues(v).accent).toBe(PRESETS.spazia.accent);
    expect(fromValues(v).density).toBe(PRESETS.classic.density);
  });
});

describe("ingreso", () => {
  it("solo acepta rutas relativas de la interfaz como retorno", () => {
    expect(loginUrl()).toBe("/auth/login");
    expect(loginUrl("/admin/users")).toBe("/auth/login?return_to=%2Fadmin%2Fusers");
    expect(loginUrl("//evil")).toBe("/auth/login");
    expect(loginUrl("https://evil.example")).toBe("/auth/login");
  });
  it("muestra la clave del enlace del autenticador en grupos de cuatro", () => {
    expect(secretOf("otpauth://totp/Spazia:ana?secret=ABCDEFGHIJKL&issuer=Spazia")).toBe("ABCD EFGH IJKL");
    expect(secretOf("no es un enlace")).toBe("");
  });
});
