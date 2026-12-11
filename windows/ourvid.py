"""
OurVid untuk Windows.

Tampilan: HTML (ui/index.html) di jendela pywebview (WebView2).
Mesin download: yt-dlp.exe + ffmpeg.exe + deno.exe yang ikut terpasang di folder aplikasi.
Kode aktivasi: dicek ke database yang sama dengan menu "Kode OurVid" di Ned Private Hub.

© Offiziell Ned
"""
import json
import math
import os
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone

import webview

APP_NAME = "OurVid"
SUPABASE_URL = "https://fgrvmsrzveavrwqwrbtc.supabase.co"
# Kunci publik Supabase (memang boleh ada di aplikasi). Daftar kode tetap terkunci di database.
SUPABASE_KEY = "sb_publishable_aLcD5J1ygxx75LaOK5ipUw_sklL2OET"
OFFLINE_GRACE_DAYS = 7
DAY = 86400.0

IS_WIN = os.name == "nt"
NO_WINDOW = 0x08000000 if IS_WIN else 0  # CREATE_NO_WINDOW: jangan munculkan jendela CMD

VIDEO_QUALITIES = [("Terbaik", None), ("1080p", 1080), ("720p", 720), ("480p", 480)]
AUDIO_QUALITIES = [("320k", 320), ("256k", 256), ("192k", 192), ("128k", 128)]


# ---------------------------------------------------------------- lokasi file

def app_dir():
    if getattr(sys, "frozen", False):
        return os.path.dirname(sys.executable)
    return os.path.dirname(os.path.abspath(__file__))


def resource(*parts):
    base = getattr(sys, "_MEIPASS", app_dir())
    return os.path.join(base, *parts)


def data_dir():
    base = os.environ.get("APPDATA") or os.path.expanduser("~")
    d = os.path.join(base, APP_NAME)
    os.makedirs(d, exist_ok=True)
    return d


def find_tool(name):
    exe = name + (".exe" if IS_WIN else "")
    for d in (app_dir(), os.path.join(app_dir(), "bin"), getattr(sys, "_MEIPASS", "")):
        if d and os.path.isfile(os.path.join(d, exe)):
            return os.path.join(d, exe)
    return shutil.which(name)


def default_save_dir():
    return os.path.join(os.path.expanduser("~"), "Downloads", APP_NAME)


# ---------------------------------------------------------------- simpan pengaturan

class Store:
    """File JSON kecil di %APPDATA%\\OurVid. Pengaturan tetap ada walau aplikasi ditutup."""

    def __init__(self, name, defaults):
        self.path = os.path.join(data_dir(), name)
        self.data = dict(defaults)
        try:
            with open(self.path, "r", encoding="utf-8") as f:
                self.data.update(json.load(f))
        except (OSError, ValueError):
            pass
        self.lock = threading.Lock()

    def get(self, key, default=None):
        return self.data.get(key, default)

    def set(self, **kv):
        with self.lock:
            self.data.update(kv)
            tmp = self.path + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(self.data, f, ensure_ascii=False, indent=2)
            os.replace(tmp, self.path)

    def clear(self, *keys):
        with self.lock:
            for k in keys:
                self.data.pop(k, None)
        self.set()


settings = Store("settings.json", {
    "save_dir": default_save_dir(),
    "mode": "video",
    "quality": 0,
    "playlist": False,
    "last_update_check": 0,
})
license_store = Store("license.json", {})


# ---------------------------------------------------------------- kode aktivasi

def machine_id():
    """ID PC: MachineGuid Windows (tetap sama walau aplikasi di-uninstall/instal ulang)."""
    if IS_WIN:
        try:
            import winreg
            k = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\Microsoft\Cryptography",
                               0, winreg.KEY_READ | winreg.KEY_WOW64_64KEY)
            guid, _ = winreg.QueryValueEx(k, "MachineGuid")
            if guid:
                return "w-" + str(guid).lower()
        except OSError:
            pass
    saved = license_store.get("device_id")
    if not saved:
        import uuid
        saved = "w-u-" + str(uuid.uuid4())
        license_store.set(device_id=saved)
    return saved


def parse_time(s):
    if not s:
        return None
    try:
        return datetime.fromisoformat(str(s).replace("Z", "+00:00")).timestamp()
    except ValueError:
        return None


def normalize_code(text):
    raw = re.sub(r"[^A-Za-z0-9]", "", text or "").upper()
    if len(raw) == 14 and raw.startswith("OV"):
        return f"OV-{raw[2:6]}-{raw[6:10]}-{raw[10:14]}"
    return (text or "").strip().upper()


REASONS = {
    "not_found": "Kode tidak ditemukan. Cek lagi penulisannya.",
    "revoked": "Kode ini sudah dinonaktifkan.",
    "expired": "Masa aktif kode sudah habis.",
    "invalid": "Format kode tidak valid.",
}


def verify_code(code):
    """Panggil fungsi ourvid_verify di database. Hasil: ('ok', data) / ('rejected', pesan) / ('network', pesan)."""
    body = json.dumps({
        "p_code": code,
        "p_device": machine_id(),
        "p_device_name": f"PC Windows · {socket.gethostname()}"[:80],
    }).encode("utf-8")
    req = urllib.request.Request(
        f"{SUPABASE_URL}/rest/v1/rpc/ourvid_verify", data=body, method="POST",
        headers={"apikey": SUPABASE_KEY, "Content-Type": "application/json", "Accept": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            data = json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return "network", f"Server sedang bermasalah (kode {e.code}). Coba lagi nanti."
    except (urllib.error.URLError, OSError, ValueError):
        return "network", "Tidak ada koneksi internet. Coba lagi."
    if data.get("ok"):
        return "ok", data
    reason = data.get("reason")
    if reason == "device_limit":
        return "rejected", f"Kode ini sudah dipakai di {data.get('max_devices', 2)} perangkat lain."
    return "rejected", REASONS.get(reason, "Kode tidak bisa dipakai.")


def server_now():
    """Perkiraan jam server: jam server saat cek terakhir + waktu yang berlalu (jam internal PC)."""
    st = license_store.get("server_time")
    if not st:
        return time.time()
    mono_then = license_store.get("mono")
    mono_now = time.monotonic()
    boot_then = license_store.get("boot")
    if mono_then is not None and boot_then is not None and abs(boot_then - boot_time()) < 120 and mono_now >= mono_then:
        return st + (mono_now - mono_then)
    # PC sudah restart: pakai selisih jam PC, tapi tidak boleh mundur
    return st + max(0.0, time.time() - license_store.get("wall", st))


def boot_time():
    return time.time() - time.monotonic()


def save_ok(code, data):
    license_store.set(
        code=code,
        expires=parse_time(data.get("expires_at")),
        duration=data.get("duration_days"),
        server_time=parse_time(data.get("server_time")) or time.time(),
        mono=time.monotonic(),
        boot=boot_time(),
        wall=time.time(),
    )


def lock_license():
    license_store.clear("code", "expires", "duration", "server_time", "mono", "boot", "wall")


def license_info(message=None):
    code = license_store.get("code")
    if not code:
        return {"active": False, "message": message}
    now = server_now()
    expires = license_store.get("expires")
    since = now - (license_store.get("server_time") or 0)
    if expires and expires <= now:
        return {"active": False, "message": "Masa aktif kode sudah habis.", "code": code}
    if since > OFFLINE_GRACE_DAYS * DAY:
        return {"active": False, "message": "Perlu internet untuk mengecek kode.", "code": code}
    remaining = None if not expires else max(0, math.ceil((expires - now - 60) / DAY))
    return {
        "active": True,
        "code": code,
        "duration": license_store.get("duration"),
        "package": package_label(license_store.get("duration")),
        "remaining": remaining,
        "expires_label": fmt_date(expires) if expires else None,
    }


def package_label(days):
    if not days:
        return "Seumur hidup"
    if days == 365:
        return "1 tahun"
    if days >= 60 and days % 30 == 0:
        return f"{days // 30} bulan"
    return f"{days} hari"


BULAN = ["Januari", "Februari", "Maret", "April", "Mei", "Juni", "Juli",
         "Agustus", "September", "Oktober", "November", "Desember"]


def fmt_date(ts):
    d = datetime.fromtimestamp(ts)
    return f"{d.day} {BULAN[d.month - 1]} {d.year}"


# ---------------------------------------------------------------- clipboard

def read_clipboard():
    if not IS_WIN:
        return ""
    import ctypes
    from ctypes import wintypes
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    user32.GetClipboardData.restype = wintypes.HANDLE
    kernel32.GlobalLock.argtypes = [wintypes.HGLOBAL]
    kernel32.GlobalLock.restype = wintypes.LPVOID
    kernel32.GlobalUnlock.argtypes = [wintypes.HGLOBAL]
    CF_UNICODETEXT = 13
    if not user32.OpenClipboard(None):
        return ""
    try:
        h = user32.GetClipboardData(CF_UNICODETEXT)
        if not h:
            return ""
        p = kernel32.GlobalLock(h)
        try:
            return ctypes.wstring_at(p) if p else ""
        finally:
            kernel32.GlobalUnlock(h)
    finally:
        user32.CloseClipboard()


# ---------------------------------------------------------------- yt-dlp

def run_quiet(args, timeout=None):
    return subprocess.run(args, capture_output=True, text=True, encoding="utf-8", errors="replace",
                          timeout=timeout, creationflags=NO_WINDOW)


def base_args():
    args = [find_tool("yt-dlp") or "yt-dlp", "--no-warnings", "--ignore-config"]
    deno = find_tool("deno")
    if deno:
        args += ["--js-runtimes", f"deno:{deno}"]
    ffmpeg = find_tool("ffmpeg")
    if ffmpeg:
        args += ["--ffmpeg-location", os.path.dirname(ffmpeg)]
    cookies = os.path.join(data_dir(), "cookies.txt")
    if os.path.isfile(cookies):
        args += ["--cookies", cookies]
    return args


def friendly_error(text):
    t = text or ""
    if "Unsupported URL" in t:
        return "Link ini belum didukung."
    if re.search(r"private|login|sign in|cookies", t, re.I):
        return "Konten ini butuh login. Pilih file cookies.txt lalu coba lagi."
    if re.search(r"Unable to download|getaddrinfo|timed out|network", t, re.I):
        return "Koneksi bermasalah. Cek internet lalu coba lagi."
    for line in t.splitlines():
        if line.startswith("ERROR:"):
            return line[6:].strip()[:160]
    return "Download gagal. Coba lagi."


PROGRESS_RE = re.compile(r"^OVP\s+([\d.]+)%?\|(.*?)\|(.*)$")
ITEM_RE = re.compile(r"Downloading item (\d+) of (\d+)")


class Api:
    """Fungsi yang dipanggil dari tampilan (window.pywebview.api.*)."""

    def __init__(self):
        self.window = None
        self.proc = None
        self.cancelled = False
        self.check_seq = 0

    # ---- untuk tampilan
    def _emit(self, fn, *args):
        if self.window:
            payload = ",".join(json.dumps(a) for a in args)
            try:
                self.window.evaluate_js(f"window.ov && window.ov.{fn}({payload})")
            except Exception:
                pass

    def init(self):
        info = license_info()
        code = license_store.get("code")
        if code:
            threading.Thread(target=self._refresh_license, args=(code,), daemon=True).start()
        threading.Thread(target=self._update_ytdlp, daemon=True).start()
        return {
            "settings": {
                "save_dir": settings.get("save_dir"),
                "mode": settings.get("mode"),
                "quality": settings.get("quality"),
                "playlist": settings.get("playlist"),
            },
            "has_cookies": os.path.isfile(os.path.join(data_dir(), "cookies.txt")),
            "license": info,
            "tools_ok": bool(find_tool("yt-dlp")),
        }

    def _refresh_license(self, code):
        kind, res = verify_code(code)
        if kind == "ok":
            save_ok(code, res)
            self._emit("onLicense", license_info())
        elif kind == "rejected":
            lock_license()
            self._emit("onLicense", license_info(res))
        else:
            self._emit("onLicense", license_info())

    def _update_ytdlp(self):
        # yt-dlp perlu diperbarui supaya YouTube dkk. tetap bisa (maks. sekali sehari)
        if time.time() - (settings.get("last_update_check") or 0) < DAY:
            return
        exe = find_tool("yt-dlp")
        if not exe:
            return
        try:
            run_quiet([exe, "-U"], timeout=180)
            settings.set(last_update_check=time.time())
        except Exception:
            pass

    def save_settings(self, data):
        allowed = {k: data[k] for k in ("mode", "quality", "playlist") if k in data}
        if allowed:
            settings.set(**allowed)
        return True

    def paste(self):
        return read_clipboard()

    def choose_folder(self):
        kind = getattr(getattr(webview, "FileDialog", None), "FOLDER", None)
        if kind is None:
            kind = webview.FOLDER_DIALOG
        start = settings.get("save_dir") or default_save_dir()
        res = self.window.create_file_dialog(kind, directory=start if os.path.isdir(start) else "")
        if res:
            path = res[0] if isinstance(res, (list, tuple)) else res
            settings.set(save_dir=path)
            return path
        return None

    def open_folder(self):
        d = settings.get("save_dir") or default_save_dir()
        os.makedirs(d, exist_ok=True)
        if IS_WIN:
            os.startfile(d)  # noqa
        return True

    def choose_cookies(self):
        kind = getattr(getattr(webview, "FileDialog", None), "OPEN", None)
        if kind is None:
            kind = webview.OPEN_DIALOG
        res = self.window.create_file_dialog(kind, file_types=("Cookies (*.txt)", "Semua file (*.*)"))
        if not res:
            return {"ok": False}
        src = res[0] if isinstance(res, (list, tuple)) else res
        try:
            shutil.copyfile(src, os.path.join(data_dir(), "cookies.txt"))
            return {"ok": True}
        except OSError:
            return {"ok": False, "message": "File cookies tidak bisa dibaca."}

    def clear_cookies(self):
        try:
            os.remove(os.path.join(data_dir(), "cookies.txt"))
        except OSError:
            pass
        return True

    # ---- kode aktivasi
    def activate(self, text):
        code = normalize_code(text)
        if len(code) < 6:
            return {"ok": False, "message": "Masukkan kode aktivasi dulu."}
        kind, res = verify_code(code)
        if kind == "ok":
            save_ok(code, res)
            return {"ok": True, "license": license_info()}
        return {"ok": False, "message": res}

    def license(self, refresh=False):
        code = license_store.get("code")
        if refresh and code:
            self._refresh_license(code)
        return license_info()

    # ---- cek kualitas link
    def check_link(self, url):
        self.check_seq += 1
        seq = self.check_seq
        url = (url or "").strip()
        if not url.startswith("http"):
            return {"seq": seq, "ok": False}
        try:
            r = run_quiet(base_args() + ["-J", "--no-playlist", "--skip-download", url], timeout=60)
            info = json.loads(r.stdout or "{}")
        except Exception:
            return {"seq": seq, "ok": False}
        heights = [f.get("height") for f in info.get("formats") or []
                   if (f.get("vcodec") or "none") != "none" and f.get("height")]
        return {"seq": seq, "ok": True, "title": info.get("title"), "max_height": max(heights) if heights else None}

    # ---- download
    def download(self, opts):
        if self.proc:
            return {"ok": False, "message": "Masih ada download yang berjalan."}
        if not license_info().get("active"):
            return {"ok": False, "need_activation": True}
        urls = [u.strip() for u in (opts.get("links") or "").splitlines() if u.strip()]
        if not urls:
            return {"ok": False, "message": "Tempel link dulu."}
        save_dir = settings.get("save_dir") or default_save_dir()
        try:
            os.makedirs(save_dir, exist_ok=True)
        except OSError:
            return {"ok": False, "message": "Folder simpan tidak bisa dibuat. Pilih folder lain."}
        threading.Thread(target=self._run, args=(urls, opts, save_dir), daemon=True).start()
        return {"ok": True}

    def cancel(self):
        self.cancelled = True
        p = self.proc
        if p and p.poll() is None:
            if IS_WIN:
                run_quiet(["taskkill", "/T", "/F", "/PID", str(p.pid)])
            else:
                p.kill()
        return True

    def _build_args(self, url, opts, save_dir):
        mode = opts.get("mode", "video")
        qi = int(opts.get("quality") or 0)
        playlist = bool(opts.get("playlist"))
        name = "%(title).150B [%(id)s].%(ext)s"
        out = os.path.join(save_dir, "%(playlist_title,uploader|Playlist)s", name) if playlist else os.path.join(save_dir, name)
        args = base_args() + [
            "-o", out, "--newline", "--no-mtime", "--windows-filenames",
            "--retries", "10", "--fragment-retries", "10", "--concurrent-fragments", "4",
            "--progress-template", "download:OVP %(progress._percent_str)s|%(progress._speed_str)s|%(progress._eta_str)s",
        ]
        args += ["--yes-playlist", "--ignore-errors"] if playlist else ["--no-playlist"]
        if mode == "audio":
            kbps = AUDIO_QUALITIES[min(qi, 3)][1]
            args += ["-f", "ba/b", "-x", "--audio-format", "mp3", "--audio-quality", f"{kbps}K",
                     "--embed-thumbnail", "--convert-thumbnails", "jpg", "--add-metadata"]
        else:
            h = VIDEO_QUALITIES[min(qi, 3)][1]
            fmt = f"bv*[height<={h}]+ba/b[height<={h}]/bv*+ba/b" if h else "bv*+ba/b"
            args += ["-f", fmt, "-S", "res,ext:mp4:m4a", "--merge-output-format", "mp4"]
        return args + [url]

    def _run(self, urls, opts, save_dir):
        self.cancelled = False
        ok = fail = 0
        last_error = ""
        kind = "MP3" if opts.get("mode") == "audio" else "video"
        qlabel = (AUDIO_QUALITIES if opts.get("mode") == "audio" else VIDEO_QUALITIES)[min(int(opts.get("quality") or 0), 3)][0]
        for i, url in enumerate(urls, 1):
            if self.cancelled:
                break
            prefix = f"Link {i}/{len(urls)} · " if len(urls) > 1 else ""
            self._emit("onProgress", 0, f"{prefix}Mengunduh {kind} · {qlabel}")
            try:
                self.proc = subprocess.Popen(
                    self._build_args(url, opts, save_dir), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                    text=True, encoding="utf-8", errors="replace", creationflags=NO_WINDOW,
                )
            except OSError:
                last_error = "Mesin download tidak ditemukan. Instal ulang OurVid."
                fail += 1
                break
            tail = []
            for raw in self.proc.stdout:
                line = raw.strip()
                if not line:
                    continue
                tail = (tail + [line])[-30:]
                m = PROGRESS_RE.match(line)
                if m:
                    try:
                        pct = float(m.group(1))
                    except ValueError:
                        continue
                    self._emit("onProgress", pct, f"{prefix}Mengunduh {kind} · {qlabel}")
                    continue
                m = ITEM_RE.search(line)
                if m:
                    self._emit("onProgress", 0, f"{prefix}Item {m.group(1)} dari {m.group(2)} · {kind} {qlabel}")
                elif line.startswith("[Merger]"):
                    self._emit("onProgress", 100, f"{prefix}Menggabungkan video & suara…")
                elif line.startswith("[ExtractAudio]"):
                    self._emit("onProgress", 100, f"{prefix}Mengubah ke MP3…")
                elif line.startswith("[EmbedThumbnail]"):
                    self._emit("onProgress", 100, f"{prefix}Memasang cover lagu…")
            code = self.proc.wait()
            self.proc = None
            if self.cancelled:
                break
            if code == 0:
                ok += 1
            else:
                fail += 1
                last_error = friendly_error("\n".join(tail))
        if self.cancelled:
            self._emit("onFinished", "cancelled", "")
        elif ok and not fail:
            self._emit("onFinished", "done", "")
        elif ok:
            self._emit("onFinished", "done", f"{fail} link gagal: {last_error}")
        else:
            self._emit("onFinished", "error", last_error or "Download gagal. Coba lagi.")


def smoke_test(out_path):
    """Dipakai GitHub Actions: buka jendela, cek tampilan + mesin download, tulis hasil, lalu tutup."""
    result = {"stage": "mulai", "tools": {n: bool(find_tool(n)) for n in ("yt-dlp", "ffmpeg", "deno")}}

    def write():
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(result, f, ensure_ascii=False, indent=2)

    def watchdog():
        time.sleep(70)
        result["timeout"] = True
        write()
        os._exit(3)

    threading.Thread(target=watchdog, daemon=True).start()
    write()
    # Cek koneksi ke database kode (yang sama dengan Ned Private Hub) memakai kode yang pasti tidak ada
    kind, msg = verify_code("OV-TEST-TIDAK-ADA0")
    result["database"] = {"kind": kind, "message": msg}
    write()
    try:
        r = run_quiet([find_tool("yt-dlp"), "--version"], timeout=60)
        result["ytdlp_version"] = r.stdout.strip()
    except Exception as e:  # noqa
        result["ytdlp_version"] = f"error: {e}"
    result["stage"] = "membuat jendela"
    write()
    api = Api()
    window = webview.create_window(APP_NAME, url=resource("ui", "index.html"), js_api=api, width=1076, height=572)
    api.window = window

    def check():
        result["stage"] = "jendela dimulai"
        write()
        try:
            result["brand"] = window.evaluate_js("document.querySelector('.brand').textContent")
            result["stage"] = "tampilan termuat"
            write()
            for _ in range(20):
                if window.evaluate_js("!!(window.pywebview && window.pywebview.api && window.pywebview.api.init)"):
                    result["api_ready"] = True
                    break
                time.sleep(0.5)
            time.sleep(2)
            result["save_dir"] = window.evaluate_js("document.getElementById('saveDir').textContent")
            result["stage"] = "selesai"
        except Exception as e:  # noqa
            import traceback
            result["ui_error"] = traceback.format_exc()
        write()
        window.destroy()
        time.sleep(3)
        os._exit(0)

    window.events.loaded += lambda: threading.Thread(target=check, daemon=True).start()
    webview.start(gui="edgechromium" if IS_WIN else None, private_mode=True)


def main():
    if len(sys.argv) > 2 and sys.argv[1] == "--smoke-test":
        try:
            smoke_test(sys.argv[2])
        except Exception:
            import traceback
            with open(sys.argv[2] + ".err", "w", encoding="utf-8") as f:
                f.write(traceback.format_exc())
            os._exit(2)
        return
    api = Api()
    window = webview.create_window(
        APP_NAME, url=resource("ui", "index.html"), js_api=api,
        width=1076, height=572, min_size=(1076, 572), resizable=True,
        background_color="#3F4126",
    )
    api.window = window
    webview.start(gui="edgechromium" if IS_WIN else None, debug=False, private_mode=False,
                  storage_path=os.path.join(data_dir(), "webview"))


if __name__ == "__main__":
    main()
