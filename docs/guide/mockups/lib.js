// Helpers for the guide's mockups.

const ICON = {
  // EditIcons.kt
  gear: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"><path d="M9.81,4.93L10.09,2.59L13.91,2.59L14.19,4.93A7.4,7.4 0 0,1 15.45,5.45L17.30,4.00L20.00,6.70L18.55,8.55A7.4,7.4 0 0,1 19.07,9.81L21.41,10.09L21.41,13.91L19.07,14.19A7.4,7.4 0 0,1 18.55,15.45L20.00,17.30L17.30,20.00L15.45,18.55A7.4,7.4 0 0,1 14.19,19.07L13.91,21.41L10.09,21.41L9.81,19.07A7.4,7.4 0 0,1 8.55,18.55L6.70,20.00L4.00,17.30L5.45,15.45A7.4,7.4 0 0,1 4.93,14.19L2.59,13.91L2.59,10.09L4.93,9.81A7.4,7.4 0 0,1 5.45,8.55L4.00,6.70L6.70,4.00L8.55,5.45A7.4,7.4 0 0,1 9.81,4.93ZM15.2,12a3.2,3.2 0 1,1 -6.4,0a3.2,3.2 0 1,1 6.4,0Z"/></svg>',
};

/** A numbered callout at (x, y) in the screen's (or any positioned parent's) px. */
function callout(parent, n, x, y) {
  const el = document.createElement('div');
  el.className = 'co';
  el.textContent = n;
  el.style.left = (x - 13) + 'px';
  el.style.top = (y - 13) + 'px';
  parent.appendChild(el);
}

/** Where an element sits inside parent. */
function boxOf(parent, el) {
  const p = parent.getBoundingClientRect(), r = el.getBoundingClientRect();
  return { x: r.left - p.left, y: r.top - p.top, w: r.width, h: r.height, cx: r.left - p.left + r.width / 2, cy: r.top - p.top + r.height / 2 };
}

function arrow(parent, x1, y1, x2, y2) {
  const el = document.createElement('div');
  el.className = 'arrow';
  const len = Math.hypot(x2 - x1, y2 - y1) - 10;
  el.style.cssText = `left:${x1}px;top:${y1 - 1.5}px;width:${len}px;transform:rotate(${Math.atan2(y2 - y1, x2 - x1)}rad)`;
  parent.appendChild(el);
}

/** A phone frame; returns its screen element. */
function phone(host, orientation = 'land') {
  const p = document.createElement('div');
  p.className = 'phone ' + orientation;
  p.innerHTML = '<div class="screen"></div><div class="cam"></div>';
  host.appendChild(p);
  return p.querySelector('.screen');
}

/** A phone showing app/<name>.png (a render of the app's own screen, 900 x 412 dp at 2x); returns (x, y) in its dp → a mark's place. */
function appShot(host, name) {
  const s = phone(host, 'land'), stage = host.closest('.stage');
  el(s, `<img src="app/${name}.png" width="900" height="412" style="display:block">`);
  return Object.assign((x, y) => { const b = boxOf(stage, s); return { x: b.x + x, y: b.y + y, w: 0, h: 0 }; }, { screen: s });
}

function el(parent, html) {
  const t = document.createElement('template');
  t.innerHTML = html.trim();
  const n = t.content.firstChild;
  parent.appendChild(n);
  return n;
}

let _lead = null;
/** A numbered tag at (tx, ty) in stage px with a leader line to (x, y), both relative to the stage. */
function tag(stage, n, x, y, tx, ty, via = []) {
  if (!_lead || _lead.parentNode !== stage) {
    _lead = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    _lead.setAttribute('class', 'lead');
    _lead.setAttribute('width', stage.offsetWidth);
    _lead.setAttribute('height', stage.offsetHeight);
    stage.appendChild(_lead);
  }
  // A leader from the badge to the dot, bending at the [via] points (listed from the dot's end).
  const l = document.createElementNS('http://www.w3.org/2000/svg', 'polyline');
  const pts = [[x, y], ...via, [tx, ty]].map(p => p.join(',')).join(' ');
  Object.entries({ points: pts, fill: 'none', stroke: '#FF6B57', 'stroke-width': 2.5, 'stroke-linejoin': 'round' }).forEach(([k, v]) => l.setAttribute(k, v));
  _lead.appendChild(l);
  const d = document.createElementNS('http://www.w3.org/2000/svg', 'circle');
  Object.entries({ cx: x, cy: y, r: 3.5, fill: '#FF6B57', stroke: '#fff', 'stroke-width': 1.5 }).forEach(([k, v]) => d.setAttribute(k, v));
  _lead.appendChild(d);
  callout(stage, n, tx, ty);
}

/** Centre of an element in stage px, nudged by (dx, dy). */
function at(stage, elm, dx = 0, dy = 0) {
  const b = boxOf(stage, elm);
  return [b.cx + dx, b.cy + dy];
}

/**
 * Numbered marks kept off the app: each badge sits in the stage's margin outside the device
 * ('t' above, 'b' below, 'l' left, 'r' right of it), with a leader line to the edge of what it
 * points at (that side's edge, so the dot never covers a label). Badges on one side keep their
 * order and are pushed apart so none overlap. items: [n, element, side, {dx, dy, at: 'c'}].
 */
function marks(stage, items, opt = {}) {
  const W = stage.offsetWidth, H = stage.offsetHeight, gapMin = 34;
  const top = opt.top ?? 22, bottom = opt.bottom ?? H - 26, left = opt.left ?? 30, right = opt.right ?? W - 30;
  const by = { t: [], b: [], l: [], r: [] };
  for (const [n, e, side, o = {}] of items) {
    const b = typeof e === 'object' && 'x' in e && !e.tagName ? e : boxOf(stage, e);
    const end = o.at === 'c' ? [b.cx ?? b.x + b.w / 2, b.cy ?? b.y + b.h / 2] : {
      t: [b.x + b.w / 2, b.y], b: [b.x + b.w / 2, b.y + b.h], l: [b.x, b.y + b.h / 2], r: [b.x + b.w, b.y + b.h / 2],
    }[side];
    end[0] += o.dx || 0; end[1] += o.dy || 0;
    const last = o.via?.length ? o.via[o.via.length - 1] : end;
    by[side].push({ n, end, via: o.via || [], pos: side === 't' || side === 'b' ? last[0] + (o.shift || 0) : last[1] + (o.shift || 0) });
  }
  for (const side of 'tblr') {
    const list = by[side].sort((a, b) => a.pos - b.pos);
    const lo = side === 't' || side === 'b' ? 24 : 24, hi = side === 't' || side === 'b' ? W - 24 : H - 24;
    for (let i = 1; i < list.length; i++) list[i].pos = Math.max(list[i].pos, list[i - 1].pos + gapMin);
    if (list.length && list[list.length - 1].pos > hi) {
      list[list.length - 1].pos = hi;
      for (let i = list.length - 2; i >= 0; i--) list[i].pos = Math.min(list[i].pos, list[i + 1].pos - gapMin);
    }
    for (const m of list) {
      m.pos = Math.max(lo, m.pos);
      const [x, y] = side === 't' ? [m.pos, top] : side === 'b' ? [m.pos, bottom] : side === 'l' ? [left, m.pos] : [right, m.pos];
      tag(stage, m.n, m.end[0], m.end[1], x, y, m.via);
    }
  }
}
