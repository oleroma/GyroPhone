// The Overlays page's settings column (OverlaysPage.cs), drawn from its parts (Parts.cs, pcwin.js): cards, switches,
// segmented buttons, chips, slider rows (name 150 px, slider at most 260 px, value 70 px), ButtonPick rows and colour
// swatches. A picture shows the column of one picked overlay inside the companion's window frame.
const OV_STYLE = `<style id="ovstyle">
.ovw{width:var(--w,700px)}.ovw .main{padding:20px 26px}
.ovw .wcard{margin-bottom:12px}
.ovw .lbl{display:inline-block;min-width:220px;border:1px solid transparent;border-radius:10px;background:var(--rest);padding:3px 9px;font-size:18px;line-height:24px;color:var(--faint);margin-bottom:10px}
.ovw .sb{font-size:12.5px;color:var(--dim);margin:4px 0 0}
.ovw .in{margin-left:20px}
.ovw .bp{display:grid;grid-template-columns:150px auto;align-items:center;margin:4px 0}.ovw .bp .wbtn{min-width:140px;justify-content:center}
.ovw .ovsw{display:flex;flex-wrap:wrap}.ovw .ovsw span{display:flex;align-items:center;gap:10px;min-width:200px;background:var(--rest);border-radius:10px;padding:6px 13px 6px 9px;margin:0 8px 8px 0;font-size:13px}.ovw .ovsw i{width:34px;height:22px;border-radius:6px;border:1px solid var(--edge);flex:none}
</style>`;
const ov = {
  tog: pc.tog,
  seg: (opts, on, id) => pc.seg(opts, on, id),
  chips: (opts, on, id) => pc.seg(opts, on, id, true),
  sl: pc.sl,
  sls: (name, f, v, id) => `<div class="wsrs"${id ? ` id="${id}"` : ''}><div class="hd"><span>${name}</span><span class="v">${v}</span></div>${pc.track(f)}</div>`,
  t: s => `<div>${s}</div>`,
  sub: s => `<div class="sb">${s}</div>`,
  hint: s => `<div class="whint">${s}</div>`,
  div: () => '<div class="wdiv"></div>',
  btn: (s, id, glyph) => `<div style="margin-top:8px">${pc.btn(s, glyph, '', id)}</div>`,
  pick: (title, value, hint, id) => `<div class="bp"${id ? ` id="${id}"` : ''}><span>${title}</span><span><span class="wbtn">${value}</span></span></div>${hint ? `<div class="whint">${hint}</div>` : ''}`,
  card: (title, body, id) => `<div class="wcard"${id ? ` id="${id}"` : ''}>${title ? `<div class="ct">${title}</div>` : ''}${body}</div>`,
  in: s => `<div class="in">${s}</div>`,
  swatches: list => `<div class="ovsw">${list.map(([n, c]) => `<span><i style="background:${c}"></i>${n}</span>`).join('')}</div>`,
};
// The picked overlay's column: its label box (faint: the kind's name, while it has no label), the tabs its kind shows, then the tab's cards.
function ovCol(stage, label, tabs, on, body, width = 700) {
  if (!document.getElementById('ovstyle')) document.head.insertAdjacentHTML('beforeend', OV_STYLE);
  return el(stage, `<div class="win ovw" style="--w:${width}px">${PC_TBAR}
  <div class="main"><span class="lbl">${label}</span>
  ${pc.tabs(tabs, on)}${body}</div></div>`);
}
// A dot right after an element's text, for a mark's leader to end on.
function textBox(stage, e) {
  const r = document.createRange(); r.selectNodeContents(e); const b = r.getBoundingClientRect(), o = stage.getBoundingClientRect();
  return { x: b.left - o.left, y: b.top - o.top, w: b.width + 8, h: b.height };
}
// An overlay colour (0xAARRGGBB, as OverlaySettings keeps it) as a swatch shows it: without its see-through part.
const argb = n => `rgb(${(n >> 16) & 255},${(n >> 8) & 255},${n & 255})`;
