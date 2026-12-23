// OurVid Web: alirkan file dari sumbernya ke iPhone (hanya link yang ditandatangani /api/info).
import crypto from 'node:crypto';

export const config = { maxDuration: 300 };

const b64d = (s) => Buffer.from(s.replace(/-/g, '+').replace(/_/g, '/'), 'base64').toString('utf8');

const TYPES = { mp4: 'video/mp4', m4a: 'audio/mp4', mp3: 'audio/mpeg', webm: 'video/webm', jpg: 'image/jpeg',
  jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', heic: 'image/heic', mov: 'video/quicktime' };

export async function GET(request) {
  const q = new URL(request.url).searchParams;
  const u = q.get('u') || '', h = q.get('h') || '', n = q.get('n') || 'ourvid', e = q.get('e') || '0', s = q.get('s') || '';
  const secret = process.env.OURVID_WEB_SECRET || '';
  const want = crypto.createHmac('sha256', secret).update([u, h, n, e].join('\n')).digest('hex').slice(0, 32);
  if (!secret || s.length !== want.length || !crypto.timingSafeEqual(Buffer.from(s), Buffer.from(want))) {
    return new Response('Link tidak valid.', { status: 403 });
  }
  if (Number(e) * 1000 < Date.now()) return new Response('Link sudah kedaluwarsa. Ulangi download.', { status: 410 });

  const src = b64d(u);
  let headers = {};
  try { headers = JSON.parse(b64d(h)); } catch { /* tanpa header tambahan */ }
  if (!headers['User-Agent'] && !headers['user-agent']) {
    headers['User-Agent'] = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1';
  }
  const range = request.headers.get('range');
  if (range) headers.Range = range;

  let up;
  try {
    up = await fetch(src, { headers, redirect: 'follow' });
  } catch {
    return new Response('Sumber file tidak bisa dihubungi.', { status: 502 });
  }
  if (!up.ok && up.status !== 206) return new Response(`Sumber file menolak (${up.status}).`, { status: 502 });

  const ext = (n.split('.').pop() || '').toLowerCase();
  const out = new Headers();
  out.set('Content-Type', TYPES[ext] || up.headers.get('content-type') || 'application/octet-stream');
  const len = up.headers.get('content-length');
  if (len) out.set('Content-Length', len);
  const cr = up.headers.get('content-range');
  if (cr) out.set('Content-Range', cr);
  out.set('Accept-Ranges', 'bytes');
  out.set('Cache-Control', 'private, no-store');
  out.set('Content-Disposition', `attachment; filename="ourvid.${ext || 'bin'}"; filename*=UTF-8''${encodeURIComponent(n)}`);
  return new Response(up.body, { status: up.status === 206 ? 206 : 200, headers: out });
}
