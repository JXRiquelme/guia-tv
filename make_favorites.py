"""Arma favoritos.json: la lista predeterminada de canales de TVOD, sin credenciales.

Lee la lista M3U actual (LIST_URL) y la lista completa del proveedor (derivada de
SERVER_XMLTV_URL) para convertir cada enlace en el número de canal del servidor, y junta
la guía asignada a cada canal en build_guide.py. Cada app arma el enlace con la cuenta
que tenga cargada, así que este archivo puede ser público.
"""
import json
import os
import re
import ssl
import sys
import urllib.parse
import urllib.request

import build_guide

CTX = ssl.create_default_context()
CTX.check_hostname = False
CTX.verify_mode = ssl.CERT_NONE


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "VLC/3.0.20 LibVLC/3.0.20"})
    return urllib.request.urlopen(req, timeout=180, context=CTX).read().decode("utf-8", "replace")


def attrs(line):
    return dict(re.findall(r'([\w-]+)="([^"]*)"', line))


def main():
    src = os.environ["SERVER_XMLTV_URL"]
    u = urllib.parse.urlparse(src)
    q = dict(urllib.parse.parse_qsl(u.query))
    base = f"{u.scheme}://{u.netloc}"
    auth = urllib.parse.urlencode({"username": q.get("username", ""), "password": q.get("password", "")})

    # enlace del proveedor -> número de canal
    ids = {}
    lines = get(f"{base}/get.php?{auth}&type=m3u_plus&output=ts").splitlines()
    for i, line in enumerate(lines):
        if line.startswith("#EXTINF") and i + 1 < len(lines):
            xid = attrs(line).get("xui-id") or attrs(line).get("tvg-chno") or ""
            if xid:
                ids[lines[i + 1].strip()] = xid

    def stream_of(url):
        url = url.strip()
        if url in ids:
            return ids[url]
        m = re.search(r"/live/[^/]+/[^/]+/(\d+)", url) or re.search(r"/(\d+)(?:\.\w+)?$", url)
        return m.group(1) if m else ""

    epg = {key: [{"src": s, "id": cid, "offset": shift} for s, cid, shift in cands]
           for key, _, cands in build_guide.CHANNELS}

    out = []
    missing = []
    cur = None
    for line in get(os.environ["LIST_URL"]).splitlines():
        line = line.strip()
        if line.startswith("#EXTINF"):
            a = attrs(line)
            cur = {"name": line.rsplit(",", 1)[-1].strip(), "tvgId": a.get("tvg-id", ""),
                   "logo": a.get("tvg-logo", ""), "options": []}
            out.append(cur)
        elif cur is not None and line and not line.startswith("#"):
            cur["options"].append({"label": "Opción 1", "stream": stream_of(line)})
        elif cur is not None and line.startswith("#EXTALT:"):
            label, _, url = line[8:].partition("|")
            cur["options"].append({"label": label.strip() or "Opción %d" % (len(cur["options"]) + 1), "stream": stream_of(url)})
    for ch in out:
        for o in ch["options"]:
            if not o["stream"]:
                missing.append(ch["name"])
        ch["options"] = [o for o in ch["options"] if o["stream"]]
        ch["epg"] = epg.get(ch["tvgId"], [])

    data = {"version": 1,
            "sources": {k: (v if k != "srv" else "provider") for k, v in build_guide.SOURCES.items()},
            "channels": out}
    with open("favoritos.json", "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=1)
    print("canales:", len(out), "sin número:", sorted(set(missing)))
    if not out:
        sys.exit("lista vacía")


if __name__ == "__main__":
    main()
