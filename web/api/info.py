"""OurVid Web: cek kode aktivasi, ambil info link pakai yt-dlp, kembalikan daftar file siap unduh.

POST /api/info  {"url", "mode": video|photo|audio, "code", "device"}
File-nya sendiri dialirkan lewat /api/file (bertanda tangan, jadi bukan proxy terbuka).
"""
import base64
import hashlib
import hmac
import json
import os
import re
import tempfile
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler

import yt_dlp

SUPABASE_URL = "https://fgrvmsrzveavrwqwrbtc.supabase.co"
SUPABASE_KEY = "sb_publishable_aLcD5J1ygxx75LaOK5ipUw_sklL2OET"
SECRET = os.environ.get("OURVID_WEB_SECRET", "")

REASONS = {
    "not_found": "Kode tidak ditemukan. Cek lagi ketikannya.",
    "revoked": "Kode ini sudah dinonaktifkan.",
    "expired": "Masa aktif kode sudah habis.",
    "device_limit": "Kode ini sudah dipakai di jumlah HP maksimal.",
    "invalid": "Format kode tidak valid.",
}

_verified = {}  # code+device -> (berlaku sampai, info)


def b64(s):
    return base64.urlsafe_b64encode(s.encode()).decode().rstrip("=")


def sign(*parts):
    msg = "\n".join(parts).encode()
    return hmac.new(SECRET.encode(), msg, hashlib.sha256).hexdigest()[:32]


def verify_code(code, device):
    key = f"{code}|{device}"
    hit = _verified.get(key)
    if hit and hit[0] > time.time():
        return True, hit[1]
    req = urllib.request.Request(
        f"{SUPABASE_URL}/rest/v1/rpc/ourvid_verify",
        data=json.dumps({"p_code": code, "p_device": device, "p_device_name": "iPhone · Safari"}).encode(),
        headers={"apikey": SUPABASE_KEY, "Authorization": f"Bearer {SUPABASE_KEY}",
                 "Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            res = json.loads(r.read() or b"{}")
    except (urllib.error.URLError, OSError, ValueError):
        return False, "Tidak bisa menghubungi server kode. Coba lagi."
    if isinstance(res, list):
        res = res[0] if res else {}
    if not res.get("ok"):
        return False, REASONS.get(res.get("reason"), "Kode tidak bisa dipakai.")
    info = {"expires_at": res.get("expires_at"), "duration_days": res.get("duration_days"),
            "server_time": res.get("server_time")}
    _verified[key] = (time.time() + 600, info)
    return True, info


def cookie_file():
    """Opsional: cookies Instagram/YouTube (format Netscape) di env OURVID_COOKIES."""
    raw = os.environ.get("OURVID_COOKIES", "").strip()
    if not raw:
        return None
    path = os.path.join(tempfile.gettempdir(), "ourvid_cookies.txt")
    if not os.path.isfile(path):
        with open(path, "w", encoding="utf-8") as f:
            f.write(raw if raw.startswith("#") else "# Netscape HTTP Cookie File\n" + raw)
    return path


def clean_name(s, limit=80):
    s = re.sub(r"[\\/:*?\"<>|\r\n\t#%&]+", " ", s or "").strip()
    s = re.sub(r"\s+", " ", s)
    return (s[:limit].strip(" .") or "ourvid")


def caption_or_title(info):
    cap = (info.get("description") or "").strip()
    if cap:
        return cap.splitlines()[0][:100]
    t = info.get("title")
    return t if t and t != "null" else None


def uploader_of(info):
    for k in ("channel", "uploader_id", "uploader"):
        v = info.get(k)
        if v and v != "null":
            return str(v)
    return None


def best_image(e):
    best, best_w = None, -1
    for k, t in enumerate(e.get("thumbnails") or []):
        u = (t or {}).get("url") or ""
        if not u.startswith("http"):
            continue
        w = t.get("width") or k
        if w >= best_w:
            best, best_w = u, w
    if not best and str(e.get("thumbnail") or "").startswith("http"):
        best = e["thumbnail"]
    return best


def ios_audio_ok(f):
    ac = (f.get("acodec") or "").lower()
    return ac in ("", "none") or ac.startswith(("mp4a", "aac", "mp3", "alac"))


def ios_ok(f):
    """Bisa diputar di iPhone: wadah MP4/MOV, video H.264/HEVC (atau tak diketahui), suara AAC."""
    vc = (f.get("vcodec") or "").lower()
    if f.get("ext") not in (None, "mp4", "mov", "m4v"):
        return False
    if vc.startswith(("vp8", "vp9", "vp09", "av01", "av1")):
        return False
    return ios_audio_ok(f)


def pick_format(e, mode):
    """Satu file utuh (tanpa ffmpeg): video yang sudah ada suaranya, atau audio saja."""
    fmts = [f for f in e.get("formats") or [] if f.get("url") and (f.get("protocol") or "https").startswith("http")
            and "m3u8" not in (f.get("protocol") or "") and "dash" not in (f.get("protocol") or "")]
    has_v = lambda f: (f.get("vcodec") or "none") != "none"
    has_a = lambda f: (f.get("acodec") or "none") != "none" or f.get("acodec") is None
    if mode == "audio":
        aud = [f for f in fmts if not has_v(f) and (f.get("acodec") or "none") != "none"]
        aud.sort(key=lambda f: (ios_audio_ok(f), f.get("ext") == "m4a", f.get("abr") or f.get("tbr") or 0))
        if aud:
            return aud[-1]
        # tidak ada audio terpisah: pakai video kecil yang ada suaranya
        both = [f for f in fmts if has_v(f) and has_a(f)]
        both.sort(key=lambda f: -(f.get("height") or 0))
        return both[-1] if both else None
    both = [f for f in fmts if has_v(f) and has_a(f)]
    if not both:
        both = [f for f in fmts if has_v(f)]
    # iPhone (app Foto) hanya bisa memutar H.264/HEVC + AAC. VP9/AV1/Opus walau berkas .mp4 tetap tidak terbaca,
    # jadi format yang cocok untuk iPhone didahulukan, baru kualitas.
    both.sort(key=lambda f: (ios_ok(f), (f.get("height") or 0), f.get("ext") == "mp4", f.get("tbr") or 0))
    return both[-1] if both else None


def friendly(err):
    t = str(err)
    low = t.lower()
    if "login" in low or "cookies" in low or "rate-limit" in low or "sign in" in low or "not a bot" in low:
        return "Situs ini minta login dari server. Coba lagi nanti, atau pasang cookies di pengaturan server."
    if "private" in low:
        return "Postingan ini privat, tidak bisa diunduh."
    if "unsupported url" in low:
        return "Link ini belum didukung."
    if "404" in low or "not found" in low or "unavailable" in low:
        return "Konten tidak ditemukan atau sudah dihapus."
    return "Gagal membaca link. Cek lagi link-nya."


def build_items(url, mode):
    opts = {"quiet": True, "no_warnings": True, "skip_download": True, "noplaylist": mode != "photo",
            "ignore_no_formats_error": True, "socket_timeout": 20, "cachedir": False}
    ck = cookie_file()
    if ck:
        opts["cookiefile"] = ck
    with yt_dlp.YoutubeDL(opts) as ydl:
        root = ydl.sanitize_info(ydl.extract_info(url, download=False))

    entries = root.get("entries")
    entries = [e for e in (entries if entries is not None else [root]) if isinstance(e, dict)]
    if mode != "photo":
        vids = [e for e in entries if any((f.get("vcodec") or "none") != "none" or f.get("acodec") not in (None, "none")
                                         for f in e.get("formats") or [])]
        entries = (vids or entries)[:1]
    uploader = uploader_of(root) or (uploader_of(entries[0]) if entries else None) or ""
    title = caption_or_title(root) or (caption_or_title(entries[0]) if entries else None) or "Postingan"
    base = clean_name(title if mode != "photo" else "_".join(x for x in (uploader, str(root.get("id") or "")) if x), 70)

    items = []
    n = len(entries)
    for i, e in enumerate(entries):
        f = pick_format(e, mode) if mode != "photo" or any(
            (x.get("vcodec") or "none") != "none" for x in e.get("formats") or []) else None
        if f:
            ext = f.get("ext") or ("m4a" if mode == "audio" else "mp4")
            if ext == "webm" and mode == "audio":
                ext = "webm"
            kind = "audio" if mode == "audio" else "video"
            headers = {k: v for k, v in (f.get("http_headers") or e.get("http_headers") or {}).items()
                       if k.lower() in ("user-agent", "referer", "origin", "cookie")}
            items.append({"kind": kind, "src": f["url"], "ext": ext, "headers": headers, "ios": ios_ok(f),
                          "size": f.get("filesize") or f.get("filesize_approx")})
        elif mode == "photo":
            img = best_image(e)
            if img:
                items.append({"kind": "photo", "src": img, "ext": "jpg", "ios": True,
                              "headers": {"Referer": "https://www.instagram.com/"}, "size": None})
    out = []
    for i, it in enumerate(items):
        num = f"_{i + 1:02d}" if len(items) > 1 else ""
        name = f"{base}{num}.{it['ext']}"
        h = b64(json.dumps(it["headers"]))
        u = b64(it["src"])
        exp = str(int(time.time()) + 6 * 3600)
        sig = sign(u, h, name, exp)
        out.append({"kind": it["kind"], "name": name, "size": it["size"], "direct": it["src"], "ios": it["ios"],
                    "file": f"/api/file?u={u}&h={h}&n={urllib.request.quote(name)}&e={exp}&s={sig}"})
    return {"title": title, "uploader": f"@{uploader}" if uploader else "", "items": out}


class handler(BaseHTTPRequestHandler):
    def _send(self, code, body):
        data = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        # Sama dengan POST, lewat query (?url=&mode=&code=&device=). Tetap butuh kode aktif.
        from urllib.parse import parse_qs, urlparse
        q = {k: v[0] for k, v in parse_qs(urlparse(self.path).query).items()}
        q["check_only"] = q.get("check_only") == "1"
        self._handle(q)

    def do_POST(self):
        try:
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0) or 0) or b"{}")
        except ValueError:
            return self._send(400, {"ok": False, "message": "Permintaan tidak valid."})
        self._handle(body)

    def _handle(self, body):
        if not SECRET:
            return self._send(500, {"ok": False, "message": "Server belum disetel (OURVID_WEB_SECRET)."})
        code = str(body.get("code") or "").strip().upper()
        device = str(body.get("device") or "")[:80]
        if not code or not device:
            return self._send(401, {"ok": False, "need_activation": True, "message": "Masukkan kode aktivasi."})
        ok, info = verify_code(code, device)
        if body.get("check_only"):
            return self._send(200 if ok else 401, {"ok": ok, "license": info if ok else None,
                                                   "message": None if ok else info, "need_activation": not ok})
        if not ok:
            return self._send(401, {"ok": False, "need_activation": True, "message": info})
        url = str(body.get("url") or "").strip()
        mode = body.get("mode") if body.get("mode") in ("video", "photo", "audio") else "video"
        if not url.startswith("http"):
            return self._send(400, {"ok": False, "message": "Tempel link yang benar dulu."})
        try:
            res = build_items(url, mode)
        except Exception as e:  # noqa
            return self._send(200, {"ok": False, "message": friendly(e)})
        if not res["items"]:
            msg = ("Tidak ada foto atau video di link ini." if mode == "photo"
                   else "Tidak ada video di link ini. Kalau isinya foto, pilih Foto." if mode == "video"
                   else "Tidak ada suara di link ini.")
            return self._send(200, {"ok": False, "message": msg})
        return self._send(200, {"ok": True, **res})
