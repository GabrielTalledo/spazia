"""Sube y deja confirmada una foto al espacio indicado (admin) para la revisión visual; imprime solo estado."""
import sys, time, urllib.request
import lib, part_more as P
from e2e_api import C
sid = sys.argv[1]; S = f"/api/v1/spaces/{sid}"; png = P._png()
c, j, *_ = C("admin", "POST", S + "/photo-uploads", {"content_type": "image/png", "size_bytes": len(png), "alt_text": "Vista de la losa en la prueba"})
urllib.request.urlopen(urllib.request.Request(j["upload_url"], data=png, method="PUT", headers=j["upload_headers"]), timeout=30)
print(C("admin", "POST", S + f"/photos/{j['space_photo_id']}/confirm")[0]); time.sleep(6)
print([i["status"] for i in C("user", "GET", S + "/photos")[1]])
