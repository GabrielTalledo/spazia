"""Orquesta las partes del E2E por API en un solo proceso (comparten el contexto)."""
import json, os, sys
import e2e_api as E
import part_booking
import part_more

STEPS = {"identity": E.fe_identity, "space": E.fe_space, "booking": part_booking.fe_booking,
         "more": part_more.run}

if __name__ == "__main__":
    out = os.environ.get("F2_OUT", os.path.join(os.environ.get("TEMP", "."), "spazia-measure", "f2-07"))
    os.makedirs(out, exist_ok=True)
    for s in (sys.argv[1:] or list(STEPS)):
        import lib; lib.totp_refresh()
        try:
            STEPS[s]()
        except Exception as e:  # una parte caída no tumba las demás
            E.chk("HARNESS", f"{s} abortó", False, repr(e))
            if s == "space":
                break
    ok = sum(1 for r in E.R if r[2])
    print(f"RESUMEN {ok}/{len(E.R)} caso(s)")
    json.dump(E.R, open(os.path.join(out, "api_run.json"), "w", encoding="utf8"), ensure_ascii=False, indent=1)
