"""Arnés de QA en la nube de F2: lee las sesiones de prueba (SD-11) de SSM sin imprimirlas ni guardarlas."""
import json, os, subprocess, sys, urllib.request, urllib.error, ssl

BASE = os.environ.get("SPAZIA_BASE", "https://d1g2zzruwt6jg.cloudfront.net")
_tokens = {}

class _NoRedir(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k): return None
_op = urllib.request.build_opener(_NoRedir)

def token(role):
    if role not in _tokens:
        env = dict(os.environ, MSYS_NO_PATHCONV="1", AWS_PAGER="")
        out = subprocess.run(["aws", "--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption",
                              "--name", f"/tesis-spazia/prod/test-sessions/{role}",
                              "--query", "Parameter.Value", "--output", "text"], capture_output=True, text=True, env=env)
        if out.returncode: raise SystemExit("sesión no disponible: " + role)
        _tokens[role] = json.loads(out.stdout.strip())
    return _tokens[role]

def call(role, method, path, body=None, raw=None, headers=None, base=None):
    h = {"Accept": "application/json", "Origin": BASE}
    if role:
        t = token(role)
        h["X-CSRF-Token"] = t["csrf"]
        h["Cookie"] = f"__Host-session={t['session']}; XSRF-TOKEN={t['csrf']}"
    data = None
    if body is not None:
        data = json.dumps(body).encode(); h["Content-Type"] = "application/json"
    if raw is not None: data = raw
    h.update(headers or {})
    req = urllib.request.Request((base or BASE) + path, data=data, method=method, headers=h)
    try:
        r = _op.open(req, timeout=30)
        code, hd, txt = r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        code, hd, txt = e.code, dict(e.headers), e.read()
    try: j = json.loads(txt)
    except Exception: j = None
    return code, j, hd, txt


def totp_refresh(role="admin"):
    """Reverifica el TOTP de la cuenta de prueba (secreto del propio valor SSM; nunca se imprime) y adopta la sesión rotada."""
    import hmac, hashlib, base64, struct, time, urllib.parse, re
    t = token(role)
    q = urllib.parse.parse_qs(urllib.parse.urlparse(t["otpauth_uri"]).query)
    key = base64.b32decode(q["secret"][0].upper() + "=" * (-len(q["secret"][0]) % 8))
    digits = int(q.get("digits", ["6"])[0]); step = int(q.get("period", ["30"])[0])
    n = int(time.time() // step)
    code = str((struct.unpack(">I", (lambda h: h[h[-1] & 15:(h[-1] & 15) + 4])(hmac.new(key, struct.pack(">Q", n), "sha1").digest()))[0] & 0x7fffffff) % 10 ** digits).zfill(digits)
    c, j, h, x = call(role, "POST", "/api/v1/auth/sessions/totp", {"code": code})
    sc = h.get("Set-Cookie", "") or h.get("set-cookie", "")
    m = re.search(r"__Host-session=([^;]+)", sc)
    if m:
        t["session"] = m.group(1)
        import hashlib as hl
        t["csrf"] = base64.urlsafe_b64encode(hl.sha256(("csrf:" + m.group(1)).encode()).digest()).decode().rstrip("=")
    return c
