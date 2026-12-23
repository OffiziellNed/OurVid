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


def tools_dir():
    """Mesin download (yt-dlp, ffmpeg, deno) disimpan di %LOCALAPPDATA%\\OurVid\\bin.
    Versi portable membawanya di dalam OurVid.exe dan membongkarnya ke sini saat pertama dibuka."""
    base = os.environ.get("LOCALAPPDATA") or data_dir()
    return os.path.join(base, APP_NAME, "bin")


TOOLS_READY = threading.Event()


def prepare_tools():
    """Bongkar tools.zip bawaan EXE portable (hanya kalau belum ada / versi berubah)."""
    try:
        bundle = resource("tools.zip")
        if not os.path.isfile(bundle):
            return
        import zipfile
        dest = tools_dir()
        os.makedirs(dest, exist_ok=True)
        marker = os.path.join(dest, "bundle.txt")
        with zipfile.ZipFile(bundle) as z:
            build = z.read("bundle.txt").decode().strip() if "bundle.txt" in z.namelist() else "?"
            try:
                with open(marker, encoding="utf-8") as f:
                    same = f.read().strip() == build
            except OSError:
                same = False
            for m in z.infolist():
                if m.filename == "bundle.txt":
                    continue
                target = os.path.join(dest, os.path.basename(m.filename))
                # yt-dlp memperbarui dirinya sendiri: jangan timpa versi yang sudah lebih baru
                if os.path.isfile(target) and (same or m.filename.lower() == "yt-dlp.exe"):
                    continue
                tmp = target + ".new"
                with z.open(m) as src, open(tmp, "wb") as out:
                    shutil.copyfileobj(src, out, 1 << 20)
                os.replace(tmp, target)
        with open(marker, "w", encoding="utf-8") as f:
            f.write(build)
    except Exception:
        pass
    finally:
        TOOLS_READY.set()


def find_tool(name):
    exe = name + (".exe" if IS_WIN else "")
    for d in (tools_dir(), app_dir(), os.path.join(app_dir(), "bin"), getattr(sys, "_MEIPASS", "")):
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
        self.busy = False
        self.check_seq = 0
        self.titles = {}

    # ---- untuk tampilan
    def _emit(self, fn, *args):
        if self.window:
            payload = ",".join(json.dumps(a) for a in args)
            try:
                self.window.evaluate_js(f"window.ov && window.ov.{fn}({payload})")
            except Exception:
                pass

    def init(self):
        TOOLS_READY.wait(300)   # pertama kali dibuka: tunggu mesin download selesai disiapkan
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
            r = run_quiet(base_args() + ["-J", "--no-playlist", "--skip-download", "--ignore-no-formats-error", url], timeout=60)
            info = json.loads(r.stdout or "{}")
        except Exception:
            return {"seq": seq, "ok": False}
        heights = [f.get("height") for f in info.get("formats") or []
                   if (f.get("vcodec") or "none") != "none" and f.get("height")]
        title = caption_or_title(info)
        if title:
            self.titles[url] = (title, uploader_of(info))
        return {"seq": seq, "ok": True, "title": title, "max_height": max(heights) if heights else None}

    # ---- download
    def download(self, opts):
        if self.busy:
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
        self.busy = True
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
            # Slide foto di postingan Instagram dilewati, bukan menggagalkan seluruh download
            "--ignore-no-formats-error",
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

    def _run_process(self, args, on_pct, on_line=None):
        """Jalankan yt-dlp, laporkan persen. Hasil: (kode keluar, 30 baris terakhir)."""
        self.proc = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                     encoding="utf-8", errors="replace", creationflags=NO_WINDOW)
        tail = []
        for raw in self.proc.stdout:
            line = raw.strip()
            if not line:
                continue
            tail = (tail + [line])[-30:]
            m = PROGRESS_RE.match(line)
            if m:
                try:
                    on_pct(float(m.group(1)))
                except ValueError:
                    pass
            elif on_line:
                on_line(line)
        code = self.proc.wait()
        self.proc = None
        return code, tail

    def _run(self, urls, opts, save_dir):
        try:
            self._run_inner(urls, opts, save_dir)
        except Exception as e:  # noqa
            self._emit("onFinished", "error", f"Download gagal: {e}", "")
        finally:
            self.busy = False
            self.proc = None

    def _run_inner(self, urls, opts, save_dir):
        self.cancelled = False
        mode = opts.get("mode", "video")
        qi = min(int(opts.get("quality") or 0), 3)
        names = {"video": "Video", "photo": "Foto", "audio": "MP3"}
        if mode == "audio":
            badge = "MP3 · " + AUDIO_QUALITIES[qi][0].upper()
        elif mode == "photo":
            badge = "FOTO"
        else:
            badge = "VIDEO · " + VIDEO_QUALITIES[qi][0].upper()
        before = snapshot(save_dir)
        ok = fail = 0
        last_error = ""
        for i, url in enumerate(urls, 1):
            if self.cancelled:
                break
            prefix = f"Link {i}/{len(urls)} · " if len(urls) > 1 else ""
            title, uploader = self.titles.get(url, (None, None))
            self._emit("onBoard", {"mode": mode, "badge": badge, "title": title or "Mengambil info…",
                                   "uploader": f"@{uploader}" if uploader else ""})
            self._emit("onProgress", 0, prefix + "Menyiapkan…")
            try:
                if mode == "photo":
                    self._run_photos(url, save_dir, prefix)
                    ok += 1
                    continue
                label = prefix + {"audio": "Mengunduh MP3", "video": "Mengunduh video"}[mode]
                state = {"pct": 0.0}

                def on_pct(p, label=label):
                    state["pct"] = p
                    self._emit("onProgress", p, label)

                def on_line(line, prefix=prefix):
                    m = ITEM_RE.search(line)
                    if m:
                        self._emit("onProgress", state["pct"], f"{prefix}Item {m.group(1)} dari {m.group(2)}")
                    elif line.startswith("[Merger]"):
                        self._emit("onProgress", 100, prefix + "Menggabungkan video & suara…")
                    elif line.startswith("[ExtractAudio]"):
                        self._emit("onProgress", 100, prefix + "Mengubah ke MP3…")
                    elif line.startswith("[EmbedThumbnail]"):
                        self._emit("onProgress", 100, prefix + "Memasang cover lagu…")

                code, tail = self._run_process(self._build_args(url, opts, save_dir), on_pct, on_line)
                if self.cancelled:
                    break
                if code == 0:
                    ok += 1
                else:
                    fail += 1
                    last_error = friendly_error("\n".join(tail))
            except OSError:
                fail += 1
                last_error = "Mesin download tidak ditemukan. Unduh ulang OurVid."
            except RuntimeError as e:
                if self.cancelled:
                    break
                fail += 1
                last_error = str(e)

        new_files = [f for f in snapshot(save_dir) if f not in before]
        if self.cancelled:
            self._emit("onFinished", "cancelled", "", "")
            return
        if ok and not new_files:
            fail, ok = fail + ok, 0
            last_error = ("Tidak ada foto atau video di link ini." if mode == "photo"
                          else "Tidak ada video di link ini. Kalau isinya foto, pilih Foto.")
        n = len(new_files)
        summary = (f"Selesai · {n} file {names[mode]} tersimpan di {short_dir(save_dir)}" if n > 1
                   else f"Selesai · {names[mode]} tersimpan di {short_dir(save_dir)}")
        if ok and not fail:
            self._emit("onFinished", "done", "", summary)
        elif ok:
            self._emit("onFinished", "done", f"{fail} link gagal: {last_error}", summary)
        else:
            self._emit("onFinished", "error", last_error or "Download gagal. Coba lagi.", "")

    def _run_photos(self, url, save_dir, prefix):
        """Mode Foto: semua slide. Foto diunduh langsung ukuran asli, video lewat yt-dlp (MP4)."""
        r = run_quiet(base_args() + ["-J", "--yes-playlist", "--ignore-no-formats-error", url], timeout=180)
        try:
            root = json.loads(r.stdout[r.stdout.index("{"):])
        except ValueError:
            raise RuntimeError(friendly_error((r.stdout or "") + "\n" + (r.stderr or "")))
        entries = root.get("entries")
        is_list = entries is not None
        entries = [e for e in (entries or [root]) if isinstance(e, dict)]
        if not entries:
            raise RuntimeError("Tidak ada foto atau video di link ini.")
        n = len(entries)
        uploader = uploader_of(root) or uploader_of(entries[0]) or ""
        title = caption_or_title(root) or caption_or_title(entries[0])
        self._emit("onBoard", {"mode": "photo", "badge": f"FOTO · {n} SLIDE" if n > 1 else "FOTO",
                               "title": title or "Postingan", "uploader": f"@{uploader}" if uploader else ""})
        base = re.sub(r"[^A-Za-z0-9._-]", "_", "_".join(
            x for x in (uploader, str(root.get("display_id") or root.get("id") or "post")) if x))[:80] or "ourvid"

        for i, e in enumerate(entries):
            if self.cancelled:
                raise RuntimeError("Dibatalkan")
            num = f"{i + 1:02d}"
            label = f"{prefix}Slide {i + 1} dari {n}" if n > 1 else prefix + "Mengunduh…"

            def report(frac, i=i, label=label):
                self._emit("onProgress", (i + max(0.0, min(1.0, frac))) / n * 100, label)

            report(0)
            has_video = any((f.get("vcodec") or "none") != "none" for f in e.get("formats") or [])
            if has_video:
                args = base_args() + [
                    "-o", os.path.join(save_dir, f"{base}_{num}.%(ext)s"), "--newline", "--no-mtime",
                    "--progress-template", "download:OVP %(progress._percent_str)s|%(progress._speed_str)s|%(progress._eta_str)s",
                    "-f", "bv*+ba/b", "-S", "res,ext:mp4:m4a", "--merge-output-format", "mp4",
                ]
                if is_list:
                    args += ["--yes-playlist", "--playlist-items", str(i + 1)]
                code, tail = self._run_process(args + [url], lambda p: report(p / 100))
                if code != 0 and not self.cancelled:
                    raise RuntimeError(friendly_error("\n".join(tail)))
            else:
                img = best_image(e)
                if img:
                    download_image(img, save_dir, f"{base}_{num}", report, lambda: self.cancelled)
            report(1)


def caption_or_title(info):
    cap = (info.get("description") or "").strip()
    if cap:
        return cap.splitlines()[0][:90]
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


def unique_path(folder, stem, ext):
    path = os.path.join(folder, f"{stem}.{ext}")
    n = 1
    while os.path.exists(path):
        path = os.path.join(folder, f"{stem} ({n}).{ext}")
        n += 1
    return path


def download_image(url, folder, stem, on_frac, is_cancelled):
    req = urllib.request.Request(url, headers={
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Safari/537.36",
        "Referer": "https://www.instagram.com/",
    })
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            ctype = r.headers.get("Content-Type", "")
            ext = "png" if "png" in ctype else "webp" if "webp" in ctype else "heic" if "heic" in ctype else "jpg"
            total = int(r.headers.get("Content-Length") or 0)
            path = unique_path(folder, stem, ext)
            done = 0
            with open(path + ".part", "wb") as f:
                while True:
                    if is_cancelled():
                        raise RuntimeError("Dibatalkan")
                    chunk = r.read(65536)
                    if not chunk:
                        break
                    f.write(chunk)
                    done += len(chunk)
                    if total:
                        on_frac(done / total)
            os.replace(path + ".part", path)
    except (urllib.error.URLError, OSError) as e:
        raise RuntimeError("Koneksi bermasalah saat mengunduh foto. Coba lagi.") from e


def snapshot(folder):
    files = set()
    for dp, _, fns in os.walk(folder):
        for fn in fns:
            if not fn.endswith((".part", ".ytdl", ".temp")):
                files.add(os.path.join(dp, fn))
    return files


def short_dir(p):
    parts = [x for x in re.split(r"[\\/]", p or "") if x]
    return "\\".join(parts[-2:]) if len(parts) > 2 else (p or "folder OurVid")


def smoke_test(out_path):
    """Dipakai GitHub Actions: buka jendela, cek tampilan + mesin download, tulis hasil, lalu tutup."""
    result = {"stage": "mulai", "tools": {n: bool(find_tool(n)) for n in ("yt-dlp", "ffmpeg", "deno")}}

    def write():
        with open(out_path, "w", encoding="utf-8") as f:
            json.dump(result, f, ensure_ascii=False, indent=2)

    def watchdog():
        time.sleep(240)
        result["timeout"] = True
        write()
        os._exit(3)

    threading.Thread(target=watchdog, daemon=True).start()
    write()
    t0 = time.time()
    prepare_tools()
    result["prepare_seconds"] = round(time.time() - t0, 1)
    result["tools"] = {n: bool(find_tool(n)) for n in ("yt-dlp", "ffmpeg", "ffprobe", "deno")}
    result["tool_paths"] = {n: find_tool(n) for n in ("yt-dlp", "ffmpeg")}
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
    threading.Thread(target=prepare_tools, daemon=True).start()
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
