"""Live diagnostics for the Shad (IranLMS) servers + web bundle method scan.

Run manually via GitHub Actions (shad-diagnostics.yml) — the sandbox has no
route to iranlms.ir. Uses only public, unauthenticated calls:
  1. getDCs discovery (plain) -> live API pool + storages
  2. getBaseInfo (plain)
  3. Anonymous encrypted envelope calls (tmp_session) to prove the wire
     format (passphrase AES, tmp_session field) is accepted by the server:
     getChats (expect structured auth error) and sendCode with an INVALID
     phone (expect INVALID_INPUT, no SMS is sent for invalid numbers).
  4. Scan the official web bundle (web.shad.ir) for reaction-related RPC
     method names, to learn whether the server supports reactions at all.
"""
import base64, json, re, secrets, socket, string, sys, urllib.request, urllib.error
socket.setdefaulttimeout(12)

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
ORIGIN = "https://web.shad.ir"
DC_URL = "https://shgetdcmess.iranlms.ir"
SERVICE_BASE = "https://shservicesbase.iranlms.ir/"
CLIENT = {"app_name": "Main", "app_version": "4.4.26", "platform": "Web",
          "package": "web.shad.ir", "lang_code": "fa"}
FALLBACKS = ["https://shadmessenger125.iranlms.ir",
             "https://shadmessenger180.iranlms.ir",
             "https://shadmessenger152.iranlms.ir"]

def post(url, payload, ctype, timeout=12):
    data = json.dumps(payload, separators=(",", ":")).encode()
    req = urllib.request.Request(url, data=data, method="POST", headers={
        "Content-Type": ctype, "Origin": ORIGIN, "Referer": ORIGIN + "/",
        "User-Agent": UA})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except Exception as e:
        return -1, f"{type(e).__name__}: {e}"

def passphrase(secret: str) -> str:
    a, b, c, d = secret[0:8], secret[8:16], secret[16:24], secret[24:32]
    n = c + a + d + b
    out = []
    for ch in n:
        if ch.isdigit():
            out.append(str((int(ch) + 5) % 10))
        else:
            out.append(chr((ord(ch) - 97 + 9) % 26 + 97))
    return "".join(out)

def enc_payload(obj, secret):
    from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
    raw = json.dumps(obj, separators=(",", ":")).encode()
    pad = 16 - len(raw) % 16
    raw += bytes([pad]) * pad
    e = Cipher(algorithms.AES(passphrase(secret).encode()),
               modes.CBC(b"\x00" * 16)).encryptor()
    return base64.b64encode(e.update(raw) + e.finalize()).decode()

def dec_payload(blob, secret):
    from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
    raw = base64.b64decode(blob)
    d = Cipher(algorithms.AES(passphrase(secret).encode()),
               modes.CBC(b"\x00" * 16)).decryptor()
    out = d.update(raw) + d.finalize()
    return out[:-out[-1]].decode("utf-8", "replace")

def anon_call(url, method, model):
    tmp = "".join(secrets.choice(string.ascii_lowercase) for _ in range(32))
    body = {"method": method, "input": model, "client": CLIENT}
    payload = {"api_version": "6", "data_enc": enc_payload(body, tmp),
               "tmp_session": tmp}
    status, text = post(url, payload, "text/plain")
    print(f"  -> HTTP {status} from {url}")
    try:
        outer = json.loads(text)
    except Exception:
        print(f"     non-JSON body: {text[:200]!r}")
        return
    print(f"     outer keys={list(outer.keys())} status={outer.get('status')!r} "
          f"status_det={outer.get('status_det')!r}")
    if outer.get("data_enc"):
        try:
            inner = json.loads(dec_payload(outer["data_enc"], tmp))
            print(f"     DECRYPTED inner status={inner.get('status')!r} "
                  f"status_det={inner.get('status_det')!r} data_keys={list((inner.get('data') or {}).keys())}")
        except Exception as e:
            print(f"     decrypt failed: {e}")

def main():
    print("== 1) getDCs discovery ==")
    st, text = post(DC_URL, {"api_version": "4", "method": "getDCs",
                             "data": {}, "client": CLIENT}, "application/json")
    print(f"getDCs HTTP {st}")
    api_urls = list(FALLBACKS)
    try:
        root = json.loads(text)
        data = root.get("data") or root
        print(f"  status={root.get('status')!r} status_det={root.get('status_det')!r}")
        print(f"  data keys={list(data.keys())}")
        if data.get("default_api_urls"):
            api_urls = list(data["default_api_urls"])
            print(f"  default_api_urls={api_urls}")
        stor = data.get("storages") or {}
        print(f"  storages: {len(stor)} entries; sample={dict(list(stor.items())[:3])}")
        for k, v in data.items():
            if k not in ("default_api_urls", "storages"):
                print(f"  {k} = {str(v)[:160]}")
    except Exception as e:
        print(f"  parse failed: {e}; body[:300]={text[:300]!r}")

    print("== 2) getBaseInfo ==")
    st, text = post(SERVICE_BASE, {"api_version": "0", "method": "getBaseInfo",
                                   "data": {}, "client": CLIENT}, "application/json")
    print(f"getBaseInfo HTTP {st} body[:400]={text[:400]!r}")

    print("== 3) anonymous encrypted envelope calls ==")
    for url in api_urls[:2] + FALLBACKS[:1]:
        print(f"getChats @ {url}")
        anon_call(url, "getChats", {})
    url0 = api_urls[0]
    print("sendCode invalid phone (with public_key omitted) @ " + url0)
    anon_call(url0, "sendCode", {"phone_number": "0", "send_type": "SMS"})

    print("== 4) web bundle reaction-method scan ==")
    try:
        req = urllib.request.Request("https://web.shad.ir/", headers={"User-Agent": UA})
        html = urllib.request.urlopen(req, timeout=12).read().decode("utf-8", "replace")
        srcs = re.findall(r'src="([^"]+\.js)"', html)
        print(f"  index scripts: {srcs[:10]}")
        pats = [b"sendReaction", b"addReaction", b"getReaction", b"Reaction",
                b"reaction", b"setReaction", b"toggleReaction"]
        for src in srcs[:8]:
            url = src if src.startswith("http") else ORIGIN + "/" + src.lstrip("/")
            try:
                with urllib.request.urlopen(
                        urllib.request.Request(url, headers={"User-Agent": UA}),
                        timeout=15) as resp:
                    js = resp.read(6_000_000)
            except Exception as e:
                print(f"  {url}: fetch failed {e}")
                continue
            hits = {p.decode(): js.count(p) for p in pats if js.count(p)}
            print(f"  {url} ({len(js)} bytes) hits={hits}")
            for p in (b"sendReaction", b"addReaction", b"setReaction", b"toggleReaction"):
                i = js.find(p)
                if i >= 0:
                    print(f"    ctx {p.decode()}: {js[max(0,i-120):i+160]!r}")
                    break
            names = set(re.findall(rb'"([a-z][A-Za-z]*[Rr]eaction[A-Za-z]*)"', js))
            if names:
                print(f"    reaction-ish quoted names: {sorted(n.decode() for n in names)[:20]}")
    except Exception as e:
        print(f"  bundle scan failed: {type(e).__name__}: {e}")
    print("PROBE DONE")

if __name__ == "__main__":
    main()
