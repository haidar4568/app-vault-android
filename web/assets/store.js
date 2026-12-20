/* JC App Store — storefront: instant search, TV remote (D-pad) navigation, focus memory, download stats,
 * live catalogue updates (cheap ETag revalidation; the grid is swapped in place, search and focus are kept). */
(() => {
  'use strict';
  const grid = document.getElementById('grid');
  const q = document.getElementById('q');
  const empty = document.getElementById('empty');
  const body = document.body;
  const tv = body.classList.contains('tv') || /Android TV|GoogleTV|Google TV|SmartTV|AFT[A-Z]|BRAVIA|AndroidTV|\bTV\b/i.test(navigator.userAgent);
  if (tv) body.classList.add('tv');
  let cards = Array.from(grid.querySelectorAll('.card'));
  const KEY = 'jcas.focus';

  /* ---------- search (in-memory, no network) ---------- */
  q.addEventListener('input', filter);
  function filter() {
    const term = q.value.trim().toLowerCase();
    let shown = 0;
    for (const c of cards) {
      const hit = !term || c.dataset.name.includes(term);
      c.hidden = !hit;
      if (hit) shown++;
    }
    empty.textContent = cards.length ? 'No apps match your search.' : 'No apps are available yet.';
    empty.hidden = shown > 0;
  }

  /* ---------- download statistics: fire-and-forget beacon, never delays the download ---------- */
  let lastClick = 0;
  grid.addEventListener('click', e => {
    const c = e.target.closest('.card');
    if (!c) return;
    const now = Date.now();
    if (now - lastClick < 1500) { e.preventDefault(); return; }   // swallow accidental double activation
    lastClick = now;
    try { sessionStorage.setItem(KEY, c.dataset.id); } catch (_) {}
    if (navigator.sendBeacon) {
      const f = new FormData(); f.append('id', c.dataset.id);
      navigator.sendBeacon('?api=hit', f);
    }
  });

  /* ---------- focus ring: shown for remote/keyboard use, also when focus is set by script on TV ---------- */
  let keys = tv;
  document.addEventListener('keydown', () => { keys = true; }, true);
  document.addEventListener('pointerdown', () => { keys = tv; }, true);
  grid.addEventListener('focusin', e => { const c = e.target.closest('.card'); if (c && keys) c.classList.add('focus'); });
  grid.addEventListener('focusout', e => { const c = e.target.closest('.card'); if (c) c.classList.remove('focus'); });

  /* ---------- spatial navigation ---------- */
  const visible = () => cards.filter(c => !c.hidden);
  const centre = el => { const r = el.getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2, r }; };

  function focusEl(el) {
    if (!el) return;
    el.focus({ preventScroll: true });
    const r = el.getBoundingClientRect();
    const top = document.querySelector('.bar').getBoundingClientRect().bottom + 14;
    if (r.top < top) window.scrollBy({ top: r.top - top, behavior: 'auto' });
    else if (r.bottom > window.innerHeight - 14) window.scrollBy({ top: r.bottom - window.innerHeight + 14, behavior: 'auto' });
    if (el.classList.contains('card')) { try { sessionStorage.setItem(KEY, el.dataset.id); } catch (_) {} }
  }

  function move(dx, dy) {
    const active = document.activeElement;
    const list = visible();
    if (active === q) {
      if (dy > 0) focusEl(nearestTo(list, q) || list[0]);
      return;
    }
    if (!active || !active.classList.contains('card')) { focusEl(list[0] || q); return; }
    const a = centre(active);
    let best = null, bestCost = Infinity;
    for (const el of list) {
      if (el === active) continue;
      const b = centre(el);
      const ddx = b.x - a.x, ddy = b.y - a.y;
      const fwd = ddx * dx + ddy * dy;
      if (fwd < 4) continue;
      const side = Math.abs(ddx * dy - ddy * dx);
      // Prefer same row/column strongly; break ties by distance.
      const cost = fwd + side * (dy ? 0.6 : 4);
      if (cost < bestCost) { bestCost = cost; best = el; }
    }
    if (best) focusEl(best);
    else if (dy < 0) focusEl(q);                 // top row → search
  }

  function nearestTo(list, el) {
    const a = centre(el); let best = null, d = Infinity;
    for (const c of list) { const b = centre(c); const dd = Math.abs(b.x - a.x) + Math.abs(b.y - a.y) * 0.2; if (dd < d) { d = dd; best = c; } }
    return best;
  }

  const DIRS = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1], 37: [-1, 0], 38: [0, -1], 39: [1, 0], 40: [0, 1] };
  document.addEventListener('keydown', e => {
    const dir = DIRS[e.key] || DIRS[e.keyCode];
    const active = document.activeElement;
    if (dir) {
      if (active === q && dir[1] === 0) return;  // let the caret move inside the search box
      if (active === q && dir[1] < 0) return;
      e.preventDefault();
      move(dir[0], dir[1]);
      return;
    }
    if ((e.key === 'Enter' || e.keyCode === 23 || e.keyCode === 13) && active && active.classList.contains('card')) {
      e.preventDefault();
      if (!e.repeat) active.click();
      return;
    }
    if ((e.key === 'Escape' || e.key === 'GoBack' || e.key === 'BrowserBack') && active === q && q.value) {
      e.preventDefault();
      q.value = ''; q.dispatchEvent(new Event('input'));
    }
  });
  q.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); const f = visible()[0]; if (f) focusEl(f); } });

  /* ---------- initial focus & restoration ---------- */
  function restore() {
    let id = null; try { id = sessionStorage.getItem(KEY); } catch (_) {}
    const target = (id && cards.find(c => c.dataset.id === id && !c.hidden)) || visible()[0];
    if (target) focusEl(target);
  }
  if (tv) requestAnimationFrame(restore);
  window.addEventListener('pageshow', e => { if (e.persisted && tv) restore(); });
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && tv && (!document.activeElement || document.activeElement === body)) restore();
  });

  /* ---------- live updates: new, changed and unpublished apps appear without reloading ---------- */
  let etag = body.dataset.etag || '';
  let checking = false, lastCheck = Date.now();
  async function check() {
    if (checking || document.hidden || !etag) return;
    checking = true; lastCheck = Date.now();
    try {
      const r = await fetch('?api=apps', { cache: 'no-cache', headers: { 'If-None-Match': etag }, credentials: 'omit' });
      const tag = r.headers.get('ETag');
      if (r.status !== 200 || !tag || tag === etag) return;
      const page = await fetch(location.pathname + location.search, { cache: 'no-cache', credentials: 'omit' });
      if (!page.ok) return;
      const doc = new DOMParser().parseFromString(await page.text(), 'text/html');
      const fresh = doc.getElementById('grid');
      if (!fresh) return;
      const focusedId = document.activeElement && document.activeElement.classList.contains('card') ? document.activeElement.dataset.id : null;
      // Keep already-loaded <img> elements whose address did not change, so logos never flash or reload.
      const old = new Map(cards.map(c => [c.dataset.id, c]));
      for (const c of fresh.querySelectorAll('.card')) {
        const prev = old.get(c.dataset.id);
        const img = c.querySelector('.ic img'), prevImg = prev && prev.querySelector('.ic img');
        if (img && prevImg && prevImg.getAttribute('src') === img.getAttribute('src')) img.replaceWith(prevImg);
      }
      grid.replaceChildren(...fresh.childNodes);
      cards = Array.from(grid.querySelectorAll('.card'));
      etag = doc.body.dataset.etag || tag;
      filter();
      if (focusedId) {
        const t = cards.find(c => c.dataset.id === focusedId && !c.hidden) || visible()[0];
        if (t) focusEl(t);
      }
    } catch (_) { /* offline: keep showing what is on screen */ }
    finally { checking = false; }
  }
  setInterval(check, 60000);
  document.addEventListener('visibilitychange', () => { if (!document.hidden && Date.now() - lastCheck > 5000) check(); });
})();
