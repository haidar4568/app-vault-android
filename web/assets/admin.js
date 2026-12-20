/* JC App Store — admin dashboard.
 * - APK inspection in the browser (ZIP central directory + binary AndroidManifest + resources.arsc), reading only the
 *   bytes it needs via Blob.slice / HTTP Range, so 200 MB+ files are never loaded into memory.
 * - Chunked, resumable uploads with live speed/ETA, stall detection, automatic retry and adaptive chunk size.
 * - Manual ordering (2.2): drag and drop (mouse, touch, pen), arrows and keyboard; categories and the apps in them.
 */
(() => {
  'use strict';
  const $ = s => document.querySelector(s);
  const CSRF = document.querySelector('meta[name=csrf]').content;
  const td8 = new TextDecoder('utf-8');
  const td16 = new TextDecoder('utf-16le');

  const fmtBytes = n => {
    if (!isFinite(n) || n < 0) n = 0;
    if (n >= 1073741824) return (n / 1073741824).toFixed(2) + ' GB';
    if (n >= 1048576) return (n / 1048576).toFixed(n >= 104857600 ? 0 : 1) + ' MB';
    return Math.max(1, Math.round(n / 1024)) + ' KB';
  };
  const fmtSpeed = b => b >= 1048576 ? (b / 1048576).toFixed(1) + ' MB/s' : Math.round(b / 1024) + ' KB/s';
  const fmtEta = s => {
    if (!isFinite(s) || s <= 0) return '';
    s = Math.round(s);
    if (s < 60) return s + ' s left';
    const m = Math.floor(s / 60);
    if (m < 60) return m + ' min ' + (s % 60) + ' s left';
    return Math.floor(m / 60) + ' h ' + (m % 60) + ' min left';
  };
  const fmtDate = t => t ? new Date(t * 1000).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' }) : '';
  const sleep = ms => new Promise(r => setTimeout(r, ms));

  /* Mobile: size dialogs to the part of the screen that is really visible (browser bars, on-screen keyboard), and keep
   * the field being typed in visible above the keyboard. CSS falls back to 100dvh where visualViewport is missing. */
  const vv = window.visualViewport;
  const syncViewport = () => {
    if (!vv) return;
    const st = document.documentElement.style;
    st.setProperty('--vvh', Math.round(vv.height) + 'px');
    st.setProperty('--vvt', Math.round(vv.offsetTop) + 'px');
  };
  const revealFocused = () => {
    const f = document.activeElement;
    if (f && f.matches('input,select,textarea') && f.closest('dialog[open] .sheet-b')) f.scrollIntoView({ block: 'nearest' });
  };
  if (vv) { vv.addEventListener('resize', () => { syncViewport(); setTimeout(revealFocused, 60); }); vv.addEventListener('scroll', syncViewport); syncViewport(); }
  document.addEventListener('focusin', e => { if (e.target.closest && e.target.closest('dialog .sheet-b')) setTimeout(revealFocused, 320); });

  async function api(action, { method = 'POST', json, form } = {}) {
    const opt = { method, headers: { 'X-CSRF': CSRF }, credentials: 'same-origin', cache: 'no-store' };
    if (json) { opt.body = JSON.stringify(json); opt.headers['Content-Type'] = 'application/json'; }
    if (form) opt.body = form;
    const r = await fetch('?api=' + action, opt);
    let data = {};
    try { data = await r.json(); } catch (_) {}
    if (!r.ok) {
      const e = new Error(data.error || ('Server error ' + r.status));
      e.status = r.status; e.data = data; throw e;
    }
    return data;
  }

  /* =====================================================================
   * APK inspection
   * ===================================================================== */
  const APK = (() => {
    const DV = u => new DataView(u.buffer, u.byteOffset, u.byteLength);

    const fileReader = file => ({ size: file.size, read: (o, n) => file.slice(o, o + n).arrayBuffer().then(b => new Uint8Array(b)) });

    async function urlReader(url) {
      const head = await fetch(url, { headers: { Range: 'bytes=0-0' }, cache: 'no-store' });
      const cr = head.headers.get('Content-Range');
      const size = cr ? parseInt(cr.split('/')[1], 10) : parseInt(head.headers.get('Content-Length') || '0', 10);
      if (head.status !== 206 || !size) throw new Error('The server does not support partial downloads for this file.');
      return {
        size,
        read: async (o, n) => {
          if (n <= 0) return new Uint8Array(0);
          const r = await fetch(url, { headers: { Range: `bytes=${o}-${o + n - 1}` }, cache: 'no-store' });
          if (r.status !== 206) throw new Error('Range request failed');
          return new Uint8Array(await r.arrayBuffer());
        }
      };
    }

    async function inflateRaw(u8) {
      const s = new Blob([u8]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
      return new Uint8Array(await new Response(s).arrayBuffer());
    }

    async function openZip(rd) {
      const tailLen = Math.min(rd.size, 65557);
      const tail = await rd.read(rd.size - tailLen, tailLen);
      const tv = DV(tail);
      let p = -1;
      for (let i = tail.length - 22; i >= 0; i--) if (tv.getUint32(i, true) === 0x06054b50) { p = i; break; }
      if (p < 0) throw new Error('This file is not a valid APK (ZIP directory not found).');
      let cdSize = tv.getUint32(p + 12, true), cdOff = tv.getUint32(p + 16, true);
      if (cdOff === 0xffffffff && p >= 20 && tv.getUint32(p - 20, true) === 0x07064b50) {
        const z = DV(await rd.read(Number(tv.getBigUint64(p - 12, true)), 56));
        cdSize = Number(z.getBigUint64(40, true)); cdOff = Number(z.getBigUint64(48, true));
      }
      if (cdOff + cdSize > rd.size) throw new Error('The APK appears to be truncated.');
      const cd = await rd.read(cdOff, cdSize), cv = DV(cd);
      const entries = new Map();
      for (let o = 0; o + 46 <= cd.length && cv.getUint32(o, true) === 0x02014b50;) {
        const nlen = cv.getUint16(o + 28, true), elen = cv.getUint16(o + 30, true), clen = cv.getUint16(o + 32, true);
        entries.set(td8.decode(cd.subarray(o + 46, o + 46 + nlen)), {
          method: cv.getUint16(o + 10, true), csize: cv.getUint32(o + 20, true), lho: cv.getUint32(o + 42, true)
        });
        o += 46 + nlen + elen + clen;
      }
      async function read(name) {
        const e = entries.get(name);
        if (!e) return null;
        const lv = DV(await rd.read(e.lho, 30));
        if (lv.getUint32(0, true) !== 0x04034b50) throw new Error('Corrupt entry ' + name);
        const data = await rd.read(e.lho + 30 + lv.getUint16(26, true) + lv.getUint16(28, true), e.csize);
        if (e.method === 0) return data;
        if (e.method === 8) return inflateRaw(data);
        throw new Error('Unsupported compression');
      }
      return { entries, read };
    }

    function stringPool(u8, off) {
      const dv = DV(u8);
      const hs = dv.getUint16(off + 2, true), count = dv.getUint32(off + 8, true);
      const utf8 = (dv.getUint32(off + 16, true) & 0x100) !== 0;
      const base = off + dv.getUint32(off + 20, true), idx = off + hs, cache = new Map();
      return {
        get(i) {
          if (i < 0 || i >= count) return null;
          if (cache.has(i)) return cache.get(i);
          let p = base + dv.getUint32(idx + i * 4, true), s;
          if (utf8) {
            if (u8[p++] & 0x80) p++;
            let n = u8[p++];
            if (n & 0x80) n = ((n & 0x7f) << 8) | u8[p++];
            s = td8.decode(u8.subarray(p, p + n));
          } else {
            let n = dv.getUint16(p, true); p += 2;
            if (n & 0x8000) { n = ((n & 0x7fff) << 16) | dv.getUint16(p, true); p += 2; }
            s = td16.decode(u8.subarray(p, p + n * 2));
          }
          cache.set(i, s);
          return s;
        }
      };
    }

    /** Binary XML → flat list of start elements with typed attributes. */
    function parseXml(u8) {
      const dv = DV(u8);
      if (dv.getUint16(0, true) !== 0x0003) throw new Error('Not a binary XML file');
      const end = Math.min(u8.length, dv.getUint32(4, true));
      let o = dv.getUint16(2, true), pool = null, depth = 0;
      const resMap = [], els = [];
      while (o + 8 <= end) {
        const type = dv.getUint16(o, true), hs = dv.getUint16(o + 2, true), size = dv.getUint32(o + 4, true);
        if (size < 8) break;
        if (type === 0x0001) pool = stringPool(u8, o);
        else if (type === 0x0180) for (let i = 0; i < (size - hs) / 4; i++) resMap.push(dv.getUint32(o + hs + i * 4, true));
        else if (type === 0x0102 && pool) {
          const x = o + hs;
          const aStart = dv.getUint16(x + 8, true), aSize = dv.getUint16(x + 10, true), aCount = dv.getUint16(x + 12, true);
          const attrs = [];
          for (let i = 0; i < aCount; i++) {
            const a = x + aStart + i * aSize, ni = dv.getUint32(a + 4, true), raw = dv.getUint32(a + 8, true);
            attrs.push({ name: pool.get(ni), resId: ni < resMap.length ? resMap[ni] : 0, raw: raw !== 0xffffffff ? pool.get(raw) : null, type: u8[a + 15], data: dv.getUint32(a + 16, true), pool });
          }
          els.push({ name: pool.get(dv.getUint32(x + 4, true)), attrs, depth: depth++ });
        } else if (type === 0x0103) depth--;
        o += size;
      }
      return els;
    }
    const attr = (el, resId, name) => el && (el.attrs.find(a => resId && a.resId === resId) || el.attrs.find(a => a.name === name)) || null;

    function parseArsc(u8) {
      const dv = DV(u8);
      if (dv.getUint16(0, true) !== 0x0002) throw new Error('Bad resources.arsc');
      let o = dv.getUint16(2, true), pool = null;
      const pkgs = new Map();
      while (o + 8 <= u8.length) {
        const type = dv.getUint16(o, true), hs = dv.getUint16(o + 2, true), size = dv.getUint32(o + 4, true);
        if (size < 8) break;
        if (type === 0x0001) pool = stringPool(u8, o);
        else if (type === 0x0200) pkgs.set(dv.getUint32(o + 8, true), { start: o, hs, size, types: null });
        o += size;
      }
      function index(pkg) {
        pkg.types = new Map();
        const end = pkg.start + pkg.size;
        for (let p = pkg.start + pkg.hs; p + 8 <= end;) {
          const t = dv.getUint16(p, true), hs = dv.getUint16(p + 2, true), sz = dv.getUint32(p + 4, true);
          if (sz < 8) break;
          if (t === 0x0201) { const id = u8[p + 8]; if (!pkg.types.has(id)) pkg.types.set(id, []); pkg.types.get(id).push({ o: p, hs }); }
          p += sz;
        }
      }
      function entry(c, eid) {
        const o = c.o, flags = u8[o + 9], count = dv.getUint32(o + 12, true), estart = dv.getUint32(o + 16, true);
        const cfg = o + 20, offs = o + c.hs;
        let eoff = -1;
        if (flags & 0x01) {
          let lo = 0, hi = count - 1;
          while (lo <= hi) {
            const mid = (lo + hi) >> 1, k = dv.getUint16(offs + mid * 4, true);
            if (k === eid) { eoff = dv.getUint16(offs + mid * 4 + 2, true) * 4; break; }
            if (k < eid) lo = mid + 1; else hi = mid - 1;
          }
        } else if (flags & 0x02) {
          if (eid < count) { const v = dv.getUint16(offs + eid * 2, true); if (v !== 0xffff) eoff = v * 4; }
        } else if (eid < count) {
          const v = dv.getUint32(offs + eid * 4, true); if (v !== 0xffffffff) eoff = v;
        }
        if (eoff < 0) return null;
        const e = o + estart + eoff, esize = dv.getUint16(e, true), ef = dv.getUint16(e + 2, true);
        let type, data;
        if (ef & 0x0008) { type = ef >>> 8; data = dv.getUint32(e + 4, true); }
        else { if (ef & 0x0001) return null; type = u8[e + esize + 3]; data = dv.getUint32(e + esize + 4, true); }
        return { density: dv.getUint16(cfg + 14, true), lang: dv.getUint16(cfg + 8, true), type, data };
      }
      function lookup(resId) {
        const pkg = pkgs.get(resId >>> 24);
        if (!pkg) return [];
        if (!pkg.types) index(pkg);
        const out = [];
        for (const c of pkg.types.get((resId >>> 16) & 0xff) || []) { const v = entry(c, resId & 0xffff); if (v) out.push(v); }
        return out;
      }
      function resolve(resId, depth = 0) {
        if (depth > 6) return [];
        const out = [];
        for (const v of lookup(resId)) {
          if (v.type === 0x01 || v.type === 0x07) for (const r of resolve(v.data, depth + 1)) out.push({ ...r, density: r.density || v.density, lang: r.lang || v.lang });
          else if (v.type === 0x03) out.push({ density: v.density, lang: v.lang, kind: 'string', value: pool.get(v.data) });
          else if (v.type >= 0x1c && v.type <= 0x1f) out.push({ density: v.density, lang: v.lang, kind: 'color', value: v.data });
        }
        return out;
      }
      return { resolve };
    }

    const rank = d => d === 0xfffe ? 100000 : d === 0xffff ? 1 : d === 0 ? 160 : d;
    const isRaster = p => /\.(png|webp|jpe?g)$/i.test(p) && !/\.9\.png$/i.test(p);
    const argb = c => `rgba(${(c >>> 16) & 255},${(c >>> 8) & 255},${c & 255},${((c >>> 24) & 255) / 255})`;

    async function bitmap(zip, path) {
      const d = await zip.read(path);
      if (!d) return null;
      try { return await createImageBitmap(new Blob([d])); } catch (_) { return null; }
    }

    async function layer(zip, arsc, el) {
      const a = attr(el, 0x01010199, 'drawable');
      if (!a) return null;
      if (a.type >= 0x1c && a.type <= 0x1f) return { color: a.data };
      if (a.type !== 0x01 || !arsc) return null;
      const c = arsc.resolve(a.data);
      const col = c.find(x => x.kind === 'color');
      if (col) return { color: col.value };
      const files = c.filter(x => x.kind === 'string' && isRaster(x.value)).sort((x, y) => rank(y.density) - rank(x.density));
      for (const f of files) { const b = await bitmap(zip, f.value); if (b) return { img: b }; }
      return null;
    }

    async function renderIcon(zip, arsc, resIds) {
      const cands = [];
      for (const id of resIds) if (id) cands.push(...arsc.resolve(id).filter(x => x.kind === 'string'));
      const xmls = cands.filter(x => /\.xml$/i.test(x.value));
      const rasters = cands.filter(x => isRaster(x.value)).sort((a, b) => rank(b.density) - rank(a.density));
      const S = 512, cv = document.createElement('canvas');
      cv.width = cv.height = S;
      const g = cv.getContext('2d');
      g.imageSmoothingQuality = 'high';
      for (const x of xmls) {
        let els;
        try { els = parseXml(await zip.read(x.value)); } catch (_) { continue; }
        if (!els.length || els[0].name !== 'adaptive-icon') continue;
        const fg = await layer(zip, arsc, els.find(e => e.name === 'foreground'));
        if (!fg || !fg.img) continue;
        const bg = await layer(zip, arsc, els.find(e => e.name === 'background'));
        if (bg && bg.color !== undefined) { g.fillStyle = argb(bg.color); g.fillRect(0, 0, S, S); }
        else if (bg && bg.img) drawCrop(g, bg.img, S);
        else { g.fillStyle = '#ffffff'; g.fillRect(0, 0, S, S); }
        drawCrop(g, fg.img, S);
        return toBlob(cv);
      }
      for (const r of rasters) {
        const b = await bitmap(zip, r.value);
        if (!b) continue;
        const s = Math.min(S, Math.max(b.width, b.height));
        cv.width = cv.height = s;
        g.clearRect(0, 0, s, s);
        g.drawImage(b, 0, 0, s, s);
        return toBlob(cv);
      }
      return null;
    }
    // Adaptive icon layers are 108dp; the visible viewport is the central 72dp.
    const drawCrop = (g, img, S) => g.drawImage(img, img.width / 6, img.height / 6, img.width * 2 / 3, img.height * 2 / 3, 0, 0, S, S);
    const toBlob = cv => new Promise(r => cv.toBlob(b => r(b), 'image/png'));

    async function inspect(rd) {
      if (typeof DecompressionStream === 'undefined') throw new Error('Automatic detection needs a newer browser. Please fill the details manually.');
      const zip = await openZip(rd);
      const manBytes = await zip.read('AndroidManifest.xml');
      if (!manBytes) throw new Error('AndroidManifest.xml is missing — this is not an installable APK.');
      const els = parseXml(manBytes);
      const man = els.find(e => e.name === 'manifest');
      const app = els.find(e => e.name === 'application');
      let arsc = null;
      try { const r = await zip.read('resources.arsc'); if (r) arsc = parseArsc(r); } catch (_) {}
      const text = a => {
        if (!a) return '';
        if (a.type === 0x03) return a.raw || a.pool.get(a.data) || '';
        if (a.type === 0x01 && arsc) {
          const s = arsc.resolve(a.data).filter(x => x.kind === 'string');
          return (s.find(x => !x.lang) || s[0] || {}).value || '';
        }
        if (a.type === 0x10 || a.type === 0x11) return String(a.data);
        return a.raw || '';
      };
      const vc = attr(man, 0x0101021b, 'versionCode');
      const info = {
        package: text(attr(man, 0, 'package')),
        versionCode: vc ? (vc.type === 0x03 ? parseInt(text(vc), 10) : vc.data >>> 0) : null,
        versionName: text(attr(man, 0x0101021c, 'versionName')),
        label: text(attr(app, 0x01010001, 'label')),
        icon: null
      };
      if (arsc && app) {
        const ic = attr(app, 0x01010002, 'icon'), round = attr(app, 0x0101052c, 'roundIcon');
        try { info.icon = await renderIcon(zip, arsc, [ic && ic.type === 0x01 ? ic.data : 0, round && round.type === 0x01 ? round.data : 0]); } catch (_) {}
      }
      return info;
    }
    return { inspect, fileReader, urlReader };
  })();

  /* =====================================================================
   * Chunked, resumable uploader
   * ===================================================================== */
  class Uploader {
    constructor(file, onUpdate) {
      this.file = file; this.onUpdate = onUpdate;
      this.key = 'jcas.up:' + [file.name, file.size, file.lastModified].join(':');
      this.offset = 0; this.state = 'starting'; this.token = null; this.xhr = null; this.cancelled = false;
      this.speed = 0; this.samples = []; this.chunk = 4 * 1048576; this.maxChunk = 16 * 1048576;
      this.done = new Promise((res, rej) => { this._res = res; this._rej = rej; });
      this.done.catch(() => {});
    }
    emit(extra) { this.onUpdate(Object.assign({ state: this.state, sent: this.offset, total: this.file.size, speed: this.speed }, extra || {})); }
    async start() {
      this.cancelled = false; this.failures = 0;
      try {
        let resume = null; try { resume = localStorage.getItem(this.key); } catch (_) {}
        const r = await api('upload_init', { json: { size: this.file.size, name: this.file.name, resume } });
        this.token = r.upload; this.offset = r.offset; this.maxChunk = r.chunk;
        this.chunk = Math.min(this.chunk, this.maxChunk);
        try { localStorage.setItem(this.key, this.token); } catch (_) {}
        this.state = 'uploading'; this.emit({ resumed: !!r.resumed && r.offset > 0 });
        await this.loop();
      } catch (e) {
        if (this.cancelled) return;
        this.state = 'error'; this.emit({ error: e.message });
      }
    }
    async loop() {
      while (this.offset < this.file.size) {
        if (this.cancelled) return;
        const end = Math.min(this.file.size, this.offset + this.chunk);
        const t0 = performance.now();
        try {
          const r = await this.send(this.file.slice(this.offset, end), this.offset);
          this.offset = r.offset; this.failures = 0;
          const secs = (performance.now() - t0) / 1000;
          if (secs < 4 && this.chunk < this.maxChunk) this.chunk = Math.min(this.maxChunk, this.chunk * 2);
          else if (secs > 20 && this.chunk > 1048576) this.chunk = Math.max(1048576, this.chunk / 2);
          this.state = 'uploading'; this.emit();
        } catch (e) {
          if (this.cancelled) return;
          if (e.status === 409 && e.data && typeof e.data.offset === 'number') { this.offset = e.data.offset; continue; }
          if (e.status === 409 && e.data && e.data.busy) { await sleep(1500); continue; }
          if (e.status === 401 || e.status === 403) throw new Error(e.message);
          if (e.status === 404 && e.data && e.data.gone) { try { localStorage.removeItem(this.key); } catch (_) {} return this.start(); }
          if (e.status === 400) throw new Error(e.message);
          this.failures++;
          this.chunk = Math.max(1048576, this.chunk / 2);
          if (this.failures > 12) throw new Error('Connection lost. Check your internet and press Retry — the upload will continue where it stopped.');
          const wait = Math.min(20, 2 ** Math.min(this.failures, 5));
          this._online = false;
          const onOnline = () => { this._online = true; };
          window.addEventListener('online', onOnline);
          for (let s = wait; s > 0 && !this.cancelled && !this._online; s--) {
            this.state = 'retrying'; this.emit({ note: (navigator.onLine === false ? 'Offline' : 'Connection interrupted') + ` — retrying in ${s}s` });
            await sleep(1000);
          }
          window.removeEventListener('online', onOnline);
          try { const st = await api('upload_status&upload=' + this.token, { method: 'GET' }); this.offset = st.offset; } catch (_) {}
        }
      }
      this.state = 'done'; this.speed = 0; this.emit();
      try { localStorage.removeItem(this.key); } catch (_) {}
      this._res(this.token);
    }
    send(blob, offset) {
      return new Promise((resolve, reject) => {
        const x = this.xhr = new XMLHttpRequest();
        x.open('POST', `?api=upload_chunk&upload=${this.token}&offset=${offset}`);
        x.setRequestHeader('X-CSRF', CSRF);
        x.setRequestHeader('Content-Type', 'application/octet-stream');
        let last = performance.now();
        const stall = setInterval(() => { if (performance.now() - last > 45000) x.abort(); }, 5000);
        x.upload.onprogress = ev => {
          const now = performance.now();
          this.sample(offset + ev.loaded, now);
          last = now;
          this.emit({ sent: offset + ev.loaded });
        };
        const fin = () => { clearInterval(stall); this.xhr = null; };
        x.onload = () => {
          fin();
          let d = {}; try { d = JSON.parse(x.responseText); } catch (_) {}
          if (x.status >= 200 && x.status < 300 && typeof d.offset === 'number') resolve(d);
          else { const e = new Error(d.error || (x.status === 413 ? 'The server rejected the chunk size. Lower limits detected — retrying smaller.' : 'Upload error ' + x.status)); e.status = x.status === 413 ? 0 : x.status; e.data = d; reject(e); }
        };
        x.onerror = x.onabort = x.ontimeout = () => { fin(); const e = new Error('network'); e.status = 0; reject(e); };
        x.send(blob);
      });
    }
    sample(bytes, now) {
      this.samples.push([now, bytes]);
      while (this.samples.length > 2 && now - this.samples[0][0] > 5000) this.samples.shift();
      const [t0, b0] = this.samples[0];
      if (now - t0 > 400) this.speed = (bytes - b0) / ((now - t0) / 1000);
    }
    cancel() {
      this.cancelled = true;
      if (this.xhr) this.xhr.abort();
      if (this.token) fetch('?api=upload_abort&upload=' + this.token, { method: 'POST', headers: { 'X-CSRF': CSRF } }).catch(() => {});
      try { localStorage.removeItem(this.key); } catch (_) {}
      this._rej(new Error('cancelled'));
    }
  }

  /* =====================================================================
   * Dashboard list
   * ===================================================================== */
  let apps = JSON.parse($('#apps-data').textContent || '[]');
  const list = $('#list');
  let orderBase = list.dataset.base || '';
  const catLabel = c => c || 'No category';

  /** Applies the server's order (sent with every change) so the list always shows the real positions. */
  function applyOrder(r) {
    if (!r || !Array.isArray(r.positions)) return;
    orderBase = r.base;
    const at = new Map(r.positions.map((p, i) => [p.id, [i, p]]));
    for (const a of apps) { const p = at.get(a.id); if (p) { a.position = p[1].position; a.category = p[1].category; } }
    // While an order change of our own is waiting to be saved, the local order is the newer one: keep it.
    if (!Order.pending()) apps.sort((x, y) => (at.has(x.id) ? at.get(x.id)[0] : 1e9) - (at.has(y.id) ? at.get(y.id)[0] : 1e9));
    const dl = $('#cat-list');
    if (dl) { dl.textContent = ''; for (const c of new Set(apps.map(a => a.category).filter(Boolean))) { const o = el('option'); o.value = c; dl.append(o); } }
  }

  function el(tag, cls, text) { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }

  /** Apps grouped by category, in display order: [{ name, items: [app…] }]. */
  function groupsOf(list) {
    const out = [];
    for (const a of list) {
      const c = a.category || '';
      let g = out.find(x => x.name === c);
      if (!g) out.push(g = { name: c, items: [] });
      g.items.push(a);
    }
    return out;
  }
  const ICON_UP = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 15 6-6 6 6"/></svg>';
  const ICON_DOWN = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg>';
  const ICON_GRIP = '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="9" cy="6" r="1.6"/><circle cx="15" cy="6" r="1.6"/><circle cx="9" cy="12" r="1.6"/><circle cx="15" cy="12" r="1.6"/><circle cx="9" cy="18" r="1.6"/><circle cx="15" cy="18" r="1.6"/></svg>';
  function moveButtons(kind, i, n, label, off) {
    const box = el('div', 'mv');
    for (const [dir, icon, word] of [[-1, ICON_UP, 'up'], [1, ICON_DOWN, 'down']]) {
      const b = el('button', 'arr'); b.type = 'button'; b.innerHTML = icon;
      b.dataset.dir = String(dir); b.dataset.kind = kind;
      b.setAttribute('aria-label', 'Move ' + label + ' ' + word);
      b.title = off ? 'Clear the search to change the order' : 'Move ' + word;
      b.disabled = off || (dir < 0 ? i === 0 : i === n - 1);
      box.append(b);
    }
    return box;
  }
  function gripButton(kind, label, off) {
    const g = el('button', 'grip'); g.type = 'button'; g.dataset.kind = kind; g.innerHTML = ICON_GRIP;
    g.setAttribute('aria-label', 'Drag to move ' + label + ' (or press the arrow keys)');
    g.title = off ? 'Clear the search to change the order' : 'Drag to move';
    g.disabled = off;
    return g;
  }

  function render() {
    const term = $('#adm-q').value.trim().toLowerCase();
    const searching = term !== '';
    list.textContent = '';
    const shown = apps.filter(a => !searching || (a.name + ' ' + a.package + ' ' + (a.category || '')).toLowerCase().includes(term));
    const groups = searching ? [{ name: null, items: shown }] : groupsOf(apps);
    const headers = !searching && (groups.length > 1 || (groups[0] && groups[0].name !== ''));
    list.classList.toggle('grouped', headers);
    groups.forEach((g, gi) => {
      let host = list;
      if (headers) {
        const box = el('section', 'grp'); box.dataset.cat = g.name;
        const h = el('div', 'grp-h');
        const label = 'category ' + catLabel(g.name);
        h.append(moveButtons('cat', gi, groups.length, label, false), el('b', '', catLabel(g.name)),
          el('span', 'grp-n', g.items.length + (g.items.length === 1 ? ' app' : ' apps')), gripButton('cat', label, false));
        host = el('div', 'grp-items');
        box.append(h, host);
        list.append(box);
      }
      g.items.forEach((a, i) => host.append(appRow(a, i, g.items.length, searching)));
    });
    $('#adm-empty').hidden = apps.length > 0;
    if (apps.length && !shown.length) { const p = el('p', 'empty', 'No apps match your search.'); list.append(p); }
    $('#st-apps').textContent = apps.length;
    $('#st-size').textContent = fmtBytes(apps.reduce((t, a) => t + (a.missing ? 0 : a.size || 0), 0));
  }

  function appRow(a, i, n, searching) {
    const row = el('article', 'row' + (a.published ? '' : ' draft'));
    row.dataset.id = a.id;
    row.append(moveButtons('app', i, n, a.name, searching));
    if (a.logo) { const im = el('img', 'lg'); im.src = a.logo; im.alt = ''; im.loading = 'lazy'; im.draggable = false; row.append(im); }
    else row.append(el('div', 'lg ph', (a.name || '?').charAt(0).toUpperCase()));
    const info = el('div', 'info');
    const t = el('div', 't', a.name);
    t.append(a.published ? el('span', 'chip live', 'Live') : el('span', 'chip draft', 'Draft'));
    if (a.category && searching) t.append(el('span', 'chip cat', a.category));
    info.append(t);
    const s = el('div', 's');
    if (a.version) s.append(el('span', '', /^v/i.test(a.version) ? a.version : 'v' + a.version));
    s.append(a.missing ? el('span', 'miss', 'APK file missing') : el('span', '', fmtBytes(a.size)));
    s.append(el('span', '', a.downloads.toLocaleString() + ' download' + (a.downloads === 1 ? '' : 's')));
    if (a.updated) s.append(el('span', '', 'Updated ' + fmtDate(a.updated)));
    if (a.package) s.append(el('span', 'pkg', a.package));
    info.append(s);
    row.append(info);
    const acts = el('div', 'acts');
    const pb = el('button', a.published ? 'btn ghost sm' : 'btn gold sm', a.published ? 'Unpublish' : 'Publish'); pb.type = 'button';
    pb.dataset.act = 'publish';
    pb.title = a.published ? 'Hide from the store and the apps (nothing is deleted)' : 'Show in the store and the apps now';
    pb.onclick = () => togglePublish(a, pb);
    if (a.missing && !a.published) pb.disabled = true;
    const eb = el('button', 'btn ghost sm', 'Edit'); eb.type = 'button'; eb.onclick = () => Editor.open(a);
    const db = el('button', 'btn ghost sm', 'Delete'); db.type = 'button'; db.onclick = () => remove(a);
    acts.append(pb, eb, db);
    row.append(acts, gripButton('app', a.name, searching));
    return row;
  }
  $('#adm-q').addEventListener('input', render);

  function ask(title, text, okLabel = 'Delete') {
    const d = $('#confirm');
    $('#cf-title').textContent = title; $('#cf-text').textContent = text;
    d.querySelector('button[value=yes]').textContent = okLabel;
    d.returnValue = 'no';
    d.showModal();
    return new Promise(r => d.addEventListener('close', () => r(d.returnValue === 'yes'), { once: true }));
  }

  async function togglePublish(a, btn) {
    btn.disabled = true; btn.classList.add('busy');
    btn.textContent = a.published ? 'Unpublishing…' : 'Publishing…';
    try {
      const r = await api('publish', { json: { id: a.id, on: !a.published } });
      Object.assign(a, r.app);
      applyOrder(r);
      render();
    } catch (e) { alert(e.message); render(); }
  }

  async function remove(a) {
    if (!(await ask('Delete ' + a.name + '?', 'The app is removed from the store immediately. Its files are deleted from storage after 6 hours (so downloads already in progress can finish).'))) return;
    try {
      const r = await api('delete', { json: { id: a.id } });
      apps = apps.filter(x => x.id !== a.id);
      applyOrder(r);
      render();
    } catch (e) { alert(e.message); }
  }

  /* =====================================================================
   * Upload / edit sheet
   * ===================================================================== */
  const Editor = (() => {
    const d = $('#editor'), form = $('#ed-form');
    const f = { name: $('#f-name'), version: $('#f-version'), vcode: $('#f-vcode'), pkg: $('#f-package'), cat: $('#f-cat'), art: $('#f-art'), pub: $('#f-pub') };
    const KIND = {
      tile: 'Padding removed — the picture fills the rounded tile.',
      floating: 'Logo centred with an even margin; black padding trimmed.',
      full: 'Fills the tile as uploaded.',
      'full-fit': 'Not square: shown whole, nothing cut off.',
      fit: 'Whole logo shown with a margin.',
      original: 'Shown exactly as uploaded.',
    };
    const note = m => { $('#art-note').textContent = m || ''; };
    const saveLabel = () => !f.pub.checked ? 'Save draft' : (cur && cur.published ? 'Publish update' : 'Publish app');
    let logoUrl = null, previewSeq = 0;
    const up = $('#up'), err = $('#ed-error'), hint = $('#ed-hint'), save = $('#ed-save');
    let cur = null, uploader = null, uploadToken = null, iconBlob = null, detectedIcon = null, pendingSave = false, saving = false;

    function reset() {
      // An upload that finished but was never saved is discarded on the server right away.
      if (uploader && uploader.state !== 'error') uploader.cancel();
      uploader = null; uploadToken = null; iconBlob = null; detectedIcon = null; pendingSave = false; saving = false;
      form.reset(); up.hidden = true; up.className = 'up'; err.hidden = true; hint.textContent = '';
      $('#drop-apk').classList.remove('has');
      setLogo(null);
      f.art.value = 'auto'; f.pub.checked = true; note('');
      save.disabled = false; save.classList.remove('busy'); save.textContent = saveLabel();
    }
    function setLogo(src) {
      const img = $('#logo-img');
      if (logoUrl && logoUrl !== src) { URL.revokeObjectURL(logoUrl); logoUrl = null; }
      if (src && src.startsWith('blob:')) logoUrl = src;
      if (src) { img.src = src; img.hidden = false; $('#logo-ph').hidden = true; }
      else { img.removeAttribute('src'); img.hidden = true; $('#logo-ph').hidden = false; }
    }
    function showError(m) { err.textContent = m; err.hidden = !m; }

    /** Asks the server to process the image exactly as the store will show it (nothing is saved). */
    async function preview() {
      const seq = ++previewSeq;
      const fd = new FormData();
      fd.append('art', f.art.value);
      if (iconBlob) fd.append('image', iconBlob, iconBlob.name || 'icon.png');
      else if (cur && cur.logoOriginal) fd.append('id', cur.id);
      else { note(''); return; }
      note('Preparing preview…');
      try {
        const r = await fetch('?api=art_preview', { method: 'POST', headers: { 'X-CSRF': CSRF }, body: fd, credentials: 'same-origin', cache: 'no-store' });
        if (seq !== previewSeq) return;
        if (!r.ok) { let m = 'Preview unavailable.'; try { m = (await r.json()).error || m; } catch (_) {} note(m); return; }
        const kind = r.headers.get('X-Art-Kind') || '';
        const b = await r.blob();
        if (seq !== previewSeq) return;
        setLogo(URL.createObjectURL(b));
        note('Preview · ' + (KIND[kind] || ''));
      } catch (e) { if (seq === previewSeq) note('Preview unavailable: ' + e.message); }
    }
    f.art.addEventListener('change', preview);
    f.pub.addEventListener('change', () => { if (!saving && !pendingSave) save.textContent = saveLabel(); });

    function open(app) {
      reset();
      cur = app || null;
      save.textContent = saveLabel();
      $('#ed-title').textContent = app ? 'Edit ' + app.name : 'Upload app';
      $('#drop-title').textContent = app ? 'Replace APK (optional)' : 'Drop APK here or click to choose';
      $('#drop-sub').textContent = app ? (app.missing ? 'The current APK file is missing — upload a new one' : 'Current: ' + fmtBytes(app.size) + ' · stays available until the new upload is validated') : 'Package name, version and icon are detected automatically';
      if (app) {
        f.name.value = app.name; f.version.value = app.version || ''; f.vcode.value = app.versionCode || ''; f.pkg.value = app.package || ''; f.cat.value = app.category || '';
        f.art.value = app.art || 'auto'; f.pub.checked = !!app.published;
        save.textContent = saveLabel();
        setLogo(app.logo || null);
        if (app.logo) note('As shown in the store · ' + (f.art.selectedOptions[0] || {}).textContent);
        if (!app.missing && (!app.package || !app.versionCode)) {
          hint.textContent = '';
          const b = el('button', 'btn ghost sm', 'Detect details from current APK'); b.type = 'button';
          b.onclick = async () => {
            b.disabled = true; b.textContent = 'Reading APK…';
            try { applyInfo(await APK.inspect(await APK.urlReader(app.apk)), true); }
            catch (e) { hint.textContent = 'Detection failed: ' + e.message; }
          };
          hint.append(b);
        }
      }
      d.showModal();
      setTimeout(() => (app ? f.name : $('#drop-apk')).focus(), 30);
    }

    function applyInfo(info, existing) {
      const fill = (input, v, force) => { if (v != null && v !== '' && (force || !input.value)) input.value = v; };
      const replacing = !!cur;
      fill(f.name, info.label, false);
      fill(f.version, info.versionName, replacing || existing);
      fill(f.vcode, info.versionCode, replacing || existing);
      if (cur && cur.package && info.package && cur.package !== info.package) {
        hint.textContent = `⚠ This APK's package (${info.package}) differs from the current one (${cur.package}). Android will treat it as a different app.`;
      } else {
        hint.textContent = `Detected ${info.package || 'unknown package'}${info.versionName ? ' · v' + info.versionName : ''}${info.versionCode ? ' (code ' + info.versionCode + ')' : ''}`;
      }
      fill(f.pkg, info.package, true);
      if (info.icon) {
        detectedIcon = info.icon;
        const url = URL.createObjectURL(info.icon);
        // Never silently replace a logo the administrator already chose.
        if (!cur || !cur.logo) { iconBlob = info.icon; setLogo(url); preview(); }
        else {
          const b = el('button', 'btn ghost sm', 'Use icon from APK'); b.type = 'button';
          b.onclick = () => { iconBlob = detectedIcon; setLogo(url); preview(); b.remove(); };
          hint.append(' ', b);
        }
      }
    }

    function pickApk(file) {
      if (!file) return;
      if (!/\.apk$/i.test(file.name)) { showError('Please choose an .apk file.'); return; }
      showError('');
      if (uploader) uploader.cancel();
      uploadToken = null;
      $('#drop-apk').classList.add('has');
      $('#drop-title').textContent = file.name;
      $('#drop-sub').textContent = fmtBytes(file.size) + ' · reading details…';
      APK.inspect(APK.fileReader(file))
        .then(info => { applyInfo(info, false); $('#drop-sub').textContent = fmtBytes(file.size) + (info.package ? ' · ' + info.package : ''); })
        .catch(e => { $('#drop-sub').textContent = fmtBytes(file.size); hint.textContent = e.message; if (/not (a valid|an installable)/.test(e.message)) showError(e.message); });
      startUpload(file);
    }

    function startUpload(file) {
      up.hidden = false; up.className = 'up';
      $('#up-retry').hidden = true; $('#up-cancel').hidden = false;
      uploader = new Uploader(file, u => progress(u));
      uploader.done.then(t => { uploadToken = t; if (pendingSave) submit(); }, () => {});
      uploader.start();
    }

    let lastPaint = 0;
    function progress(u) {
      const now = performance.now();
      if (u.state === 'uploading' && now - lastPaint < 120) return;
      lastPaint = now;
      const pct = u.total ? Math.min(100, Math.floor(u.sent / u.total * 100)) : 0;
      $('#up-pct').textContent = pct + '%';
      $('#up-fill').style.width = (u.total ? u.sent / u.total * 100 : 0) + '%';
      $('#up-bytes').textContent = fmtBytes(u.sent) + ' of ' + fmtBytes(u.total);
      $('#up-speed').textContent = u.state === 'uploading' && u.speed > 0 ? fmtSpeed(u.speed) : '';
      $('#up-eta').textContent = u.state === 'uploading' && u.speed > 0 ? fmtEta((u.total - u.sent) / u.speed) : '';
      const st = $('#up-state');
      if (u.state === 'starting') st.textContent = 'Preparing upload…';
      else if (u.state === 'uploading') st.textContent = u.resumed ? 'Resumed previous upload' : 'Uploading';
      else if (u.state === 'retrying') st.textContent = u.note;
      else if (u.state === 'done') { st.textContent = 'Upload complete'; up.className = 'up done'; $('#up-cancel').hidden = true; $('#up-pct').textContent = '100%'; $('#up-fill').style.width = '100%'; }
      else if (u.state === 'error') { st.textContent = u.error; up.className = 'up err'; $('#up-retry').hidden = false; if (pendingSave) { pendingSave = false; save.disabled = false; save.classList.remove('busy'); save.textContent = saveLabel(); } }
    }

    $('#up-retry').onclick = () => { up.className = 'up'; $('#up-retry').hidden = true; uploader.start(); };
    $('#up-cancel').onclick = () => {
      if (uploader) uploader.cancel();
      uploader = null; uploadToken = null; up.hidden = true; pendingSave = false;
      save.disabled = false; save.classList.remove('busy'); save.textContent = saveLabel();
      $('#drop-apk').classList.remove('has');
      $('#drop-title').textContent = cur ? 'Replace APK (optional)' : 'Drop APK here or click to choose';
      $('#drop-sub').textContent = 'Upload cancelled';
      $('#f-apk').value = '';
    };

    async function submit() {
      showError('');
      if (!f.name.value.trim()) { showError('Enter an app name.'); f.name.focus(); return; }
      if (f.vcode.value && !/^\d+$/.test(f.vcode.value)) { showError('Version code must be a whole number.'); return; }
      if (!cur && !uploader) { showError('Choose an APK file to upload.'); return; }
      if (uploader && uploader.state !== 'done') {
        if (uploader.state === 'error') { showError('The upload stopped. Press Retry to continue it.'); return; }
        pendingSave = true; save.disabled = true; save.classList.add('busy'); save.textContent = 'Saves after upload…';
        return;
      }
      if (saving) return;
      saving = true; save.disabled = true; save.classList.add('busy'); save.textContent = uploadToken ? 'Validating APK…' : 'Saving…';
      const fd = new FormData();
      if (cur) fd.append('id', cur.id);
      fd.append('name', f.name.value.trim());
      fd.append('version', f.version.value.trim());
      fd.append('versionCode', f.vcode.value.trim());
      fd.append('package', f.pkg.value.trim());
      fd.append('category', f.cat.value.trim());
      fd.append('art', f.art.value);
      fd.append('published', f.pub.checked ? '1' : '0');
      if (uploadToken) fd.append('upload', uploadToken);
      if (iconBlob) fd.append('icon', iconBlob, iconBlob.name || 'icon.png');
      try {
        const r = await api('save', { form: fd });
        const a = r.app;
        const old = cur && apps.find(x => x.id === cur.id);
        // New apps join the bottom of the catalogue; edits keep their place (the server decides, applyOrder shows it).
        if (old) apps[apps.indexOf(old)] = a; else apps.push(a);
        applyOrder(r);
        uploader = null;
        d.close();
        render();
      } catch (e) {
        showError(e.message);
        if (/expired|upload it again/i.test(e.message)) { uploadToken = null; uploader = null; up.hidden = true; }
      } finally {
        saving = false; pendingSave = false; save.disabled = false; save.classList.remove('busy'); save.textContent = saveLabel();
      }
    }

    form.addEventListener('submit', e => { e.preventDefault(); submit(); });
    async function tryClose() {
      if (uploader && !['done', 'error'].includes(uploader.state)) {
        if (!(await ask('Cancel the upload?', 'The APK upload is still in progress. Closing will cancel it.', 'Cancel upload'))) return;
        uploader.cancel(); uploader = null;
      } else if (uploader && uploader.state === 'done') { uploader.cancel(); uploader = null; }
      d.close();
    }
    d.querySelectorAll('[data-close]').forEach(b => b.addEventListener('click', tryClose));
    d.addEventListener('cancel', e => { e.preventDefault(); tryClose(); });
    window.addEventListener('beforeunload', e => { if (uploader && !['done', 'error'].includes(uploader.state)) { e.preventDefault(); e.returnValue = ''; } });

    function dropzone(zone, input, onFile) {
      zone.addEventListener('click', () => input.click());
      zone.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); input.click(); } });
      input.addEventListener('change', () => onFile(input.files[0]));
      zone.addEventListener('dragover', e => { e.preventDefault(); zone.classList.add('over'); });
      zone.addEventListener('dragleave', () => zone.classList.remove('over'));
      zone.addEventListener('drop', e => { e.preventDefault(); zone.classList.remove('over'); onFile(e.dataTransfer.files[0]); });
    }
    dropzone($('#drop-apk'), $('#f-apk'), pickApk);
    dropzone($('#logo-pick'), $('#f-logo'), file => {
      if (!file) return;
      if (!/^image\/(png|jpeg|webp)$/.test(file.type)) { showError('Logos must be PNG, JPEG or WebP.'); return; }
      showError(''); iconBlob = file; setLogo(URL.createObjectURL(file)); preview();
    });
    return { open };
  })();

  /* =====================================================================
   * Manual order, right in the list: ▲ ▼ buttons, a drag handle (mouse, touch, pen) and the arrow keys on a focused
   * handle. Every change is saved automatically (quick repeated presses become one request). If a save fails, the
   * last order the server confirmed is put back; if the catalogue changed elsewhere, the latest list is loaded.
   * ===================================================================== */
  const Order = (() => {
    let timer = 0, inflight = false, again = false, drag = null;
    let confirmed = apps.map(a => a.id);            // last order the server has
    const st = $('#order-state');
    let stTimer = 0;
    function state(m, kind = '') {
      clearTimeout(stTimer);
      st.textContent = m; st.className = 'order-state ' + kind;
      if (kind === 'ok') stTimer = setTimeout(() => { st.textContent = ''; st.className = 'order-state'; }, 2500);
    }

    function focusAfter(kind, key, sel) {
      const host = kind === 'cat' ? list.querySelector(`.grp[data-cat="${CSS.escape(key)}"] .grp-h`) : list.querySelector(`.row[data-id="${key}"]`);
      if (!host) return;
      let f = host.querySelector(sel);
      if (!f || f.disabled) f = host.querySelector('.arr:not([disabled])') || host.querySelector('.grip');
      if (f) f.focus({ preventScroll: true });
      const r = host.getBoundingClientRect();
      if (r.top < 70 || r.bottom > innerHeight) host.scrollIntoView({ block: 'nearest' });
    }

    function move(kind, key, dir, sel) {
      const groups = groupsOf(apps);
      if (kind === 'cat') {
        const i = groups.findIndex(g => g.name === key), j = i + dir;
        if (i < 0 || j < 0 || j >= groups.length) return;
        [groups[i], groups[j]] = [groups[j], groups[i]];
      } else {
        const g = groups.find(x => x.items.some(a => a.id === key));
        const i = g.items.findIndex(a => a.id === key), j = i + dir;
        if (j < 0 || j >= g.items.length) return;
        [g.items[i], g.items[j]] = [g.items[j], g.items[i]];
      }
      apps = groups.flatMap(g => g.items);
      render();
      focusAfter(kind, key, sel);
      changed();
    }
    const keyOf = btn => btn.dataset.kind === 'cat' ? btn.closest('.grp').dataset.cat : btn.closest('.row').dataset.id;

    list.addEventListener('click', e => {
      const b = e.target.closest('button.arr');
      if (b && !b.disabled) move(b.dataset.kind, keyOf(b), +b.dataset.dir, `.arr[data-dir="${b.dataset.dir}"]`);
    });
    list.addEventListener('keydown', e => {
      const g = e.target.closest('button.grip');
      if (!g || g.disabled || (e.key !== 'ArrowUp' && e.key !== 'ArrowDown')) return;
      e.preventDefault();
      move(g.dataset.kind, keyOf(g), e.key === 'ArrowUp' ? -1 : 1, '.grip');
    });

    /* ---- drag and drop: the item follows the pointer; neighbours make room as soon as it passes their middle ---- */
    list.addEventListener('pointerdown', e => {
      const g = e.target.closest('button.grip');
      if (!g || g.disabled || drag || (e.pointerType === 'mouse' && e.button !== 0)) return;
      e.preventDefault();
      const item = g.dataset.kind === 'cat' ? g.closest('.grp') : g.closest('.row');
      const r = item.getBoundingClientRect();
      drag = { id: e.pointerId, kind: g.dataset.kind, item, parent: item.parentElement, grab: e.clientY - r.top, y: e.clientY, y0: e.clientY, raf: 0, before: [...item.parentElement.children].indexOf(item) };
      try { g.setPointerCapture(e.pointerId); } catch (_) {}
      item.classList.add('dragging');
      document.body.classList.add('is-dragging');
      drag.raf = requestAnimationFrame(tick);
    });
    const siblings = () => [...drag.parent.children].filter(c => c !== drag.item && c.matches(drag.kind === 'cat' ? '.grp' : '.row'));
    function layout() {
      const it = drag.item;
      it.style.transform = '';
      const natural = it.getBoundingClientRect().top;
      const want = drag.y - drag.grab, h = it.offsetHeight;
      for (const s of siblings()) {
        const r = s.getBoundingClientRect(), sm = r.top + r.height / 2;
        const before = it.compareDocumentPosition(s) & Node.DOCUMENT_POSITION_PRECEDING;
        if (before && want < sm && want < natural) { drag.parent.insertBefore(it, s); return layout(); }
        if (!before && want + h > sm && want > natural) { drag.parent.insertBefore(it, s.nextSibling); return layout(); }
      }
      // An app stays inside its own list (its category); a category inside the list of categories.
      const pr = drag.parent.getBoundingClientRect();
      const y = Math.max(pr.top - 6, Math.min(pr.bottom - h + 6, want));
      it.style.transform = `translateY(${y - natural}px)`;
    }
    function tick() {
      if (!drag) return;
      const edge = Math.min(90, innerHeight * 0.15);
      let v = 0;
      // Auto-scroll only once the item is being moved towards that edge (grabbing near the edge must not scroll).
      if (drag.y < edge && drag.y < drag.y0 - 8) v = -Math.ceil((edge - drag.y) / 6);
      else if (drag.y > innerHeight - edge && drag.y > drag.y0 + 8) v = Math.ceil((drag.y - innerHeight + edge) / 6);
      if (v) scrollBy(0, v);
      layout();
      drag.raf = requestAnimationFrame(tick);
    }
    // Window-level: moving the item in the page releases pointer capture, so events are followed wherever they land.
    window.addEventListener('pointermove', e => { if (drag && e.pointerId === drag.id) { drag.y = e.clientY; e.preventDefault(); } }, { passive: false });
    function drop(e) {
      if (!drag || e.pointerId !== drag.id) return;
      cancelAnimationFrame(drag.raf);
      if (e.type !== 'pointercancel') layout();
      const { kind, item, parent, before } = drag;
      item.style.transform = ''; item.classList.remove('dragging'); document.body.classList.remove('is-dragging');
      drag = null;
      const key = kind === 'cat' ? item.dataset.cat : item.dataset.id;
      if ([...parent.children].indexOf(item) === before) { focusAfter(kind, key, '.grip'); return; }   // not moved
      // The DOM order is now the order.
      const byId = new Map(apps.map(a => [a.id, a]));
      const groups = groupsOf(apps);
      if (kind === 'cat') {
        const names = [...list.querySelectorAll(':scope > .grp')].map(x => x.dataset.cat);
        groups.sort((a, b) => names.indexOf(a.name) - names.indexOf(b.name));
      } else {
        const g = groups.find(x => x.items.some(a => a.id === key));
        g.items = [...parent.querySelectorAll(':scope > .row')].map(x => byId.get(x.dataset.id));
      }
      apps = groups.flatMap(g => g.items);
      render();
      const host = kind === 'cat' ? list.querySelector(`.grp[data-cat="${CSS.escape(key)}"]`) : list.querySelector(`.row[data-id="${key}"]`);
      if (host) { host.classList.add('dropped'); setTimeout(() => host.classList.remove('dropped'), 700); }
      focusAfter(kind, key, '.grip');
      changed();
    }
    window.addEventListener('pointerup', drop);
    window.addEventListener('pointercancel', drop);
    window.addEventListener('blur', () => { if (drag) drop({ pointerId: drag.id, type: 'pointerup' }); });

    /* ---- automatic saving ---- */
    function changed() {
      state('Saving order…', 'busy');
      clearTimeout(timer);
      timer = setTimeout(flush, 450);
    }
    async function flush() {
      timer = 0;
      if (inflight) { again = true; return; }
      inflight = true;
      const ids = apps.map(a => a.id);
      try {
        const r = await api('order', { json: { order: ids, categories: groupsOf(apps).map(g => g.name), base: orderBase } });
        confirmed = ids;
        orderBase = r.base;
        if (!again && !timer) { applyOrder(r); state('Order saved ✓', 'ok'); }
      } catch (e) {
        again = false; clearTimeout(timer); timer = 0;
        if (e.status === 409) {
          // Changed in another window or by another administrator: never overwrite it. Show the latest list.
          await reload();
          state('The catalogue was changed elsewhere. The latest order is shown; please try again.', 'err');
        } else {
          // Not saved (offline, session expired…): go back to the order the server really has.
          const pos = new Map(confirmed.map((id, i) => [id, i]));
          apps.sort((x, y) => (pos.has(x.id) ? pos.get(x.id) : 1e9) - (pos.has(y.id) ? pos.get(y.id) : 1e9));
          render();
          state('Order not saved: ' + e.message + ' The previous order is restored.', 'err');
        }
      } finally {
        inflight = false;
        if (again) { again = false; flush(); }
      }
    }
    async function reload() {
      try {
        const r = await api('list', { method: 'GET' });
        apps = r.apps; orderBase = r.base; confirmed = apps.map(a => a.id);
        render();
      } catch (_) { location.reload(); }
    }
    window.addEventListener('beforeunload', e => { if (timer || inflight) { flush(); e.preventDefault(); e.returnValue = ''; } });
    return { pending: () => !!(timer || inflight), synced: r => { confirmed = apps.map(a => a.id); } };
  })();

  function flash(m) {
    let t = $('#toast');
    if (!t) { t = el('div', 'toast'); t.id = 'toast'; t.setAttribute('role', 'status'); document.body.append(t); }
    t.textContent = m; t.classList.add('show');
    clearTimeout(flash.t); flash.t = setTimeout(() => t.classList.remove('show'), 3200);
  }

  $('#btn-new').addEventListener('click', () => Editor.open(null));
  render();

  /* =====================================================================
   * Server self-check: private files must be blocked, APKs should be served directly with Range support.
   * ===================================================================== */
  (async () => {
    const main = $('#health-main'), sub = $('#health-sub');
    const notes = [];
    let bad = false;
    try {
      for (const p of ['storage/apps.json', 'storage/password.txt']) {
        const r = await fetch(p + '?t=' + Date.now(), { method: 'HEAD', cache: 'no-store' });
        if (r.ok) { bad = true; notes.push(p + ' is publicly readable!'); }
      }
      const limits = await api('limits', { method: 'GET' });
      const sample = apps.find(a => !a.missing);
      let direct = limits.direct;
      if (sample) {
        const url = 'storage/' + sample.apk.split('storage/').pop().split('?')[0];
        if (/^storage\/[a-f0-9]{24}-[a-f0-9]{10}\.apk$/.test(url)) {
          const r = await fetch(url, { headers: { Range: 'bytes=0-1' }, cache: 'no-store' });
          const ok = r.status === 206 && !r.headers.get('Content-Encoding');
          if (ok !== limits.direct) await api('direct', { json: { on: ok } }).catch(() => {});
          direct = ok;
          notes.push(ok ? 'Direct downloads with resume' : 'Direct downloads unavailable — using PHP fallback');
        }
      }
      notes.push('Upload chunk ' + fmtBytes(limits.chunk) + ' · PHP ' + limits.php);
      main.textContent = bad ? 'Action needed' : (direct ? 'All good' : 'Working');
      main.className = bad ? 'warn' : 'good';
      sub.textContent = notes.join(' · ');
      sub.title = notes.join('\n');
    } catch (e) {
      main.textContent = 'Unavailable'; sub.textContent = e.message;
    }
  })();
})();
