/*
 * The board editor: an infinite canvas with text, notes, shapes, pages, images, drawings and connectors.
 * Everything placed lives in #pm-world (that is what is saved); the rest of the page is the editor's UI.
 * Talks to Java with alert('pm:<command>:<argument>'); Java calls window.pmBoard.*.
 */
(function () {
  'use strict';
  if (window.pmBoard) return;
  var B = window.pmBoard = { version: 0 };

  // ------------------------------------------------------------------ helpers
  function h(tag, cls, html) { var e = document.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; }
  function svgEl(tag, attrs) { var e = document.createElementNS('http://www.w3.org/2000/svg', tag); for (var k in attrs) e.setAttribute(k, attrs[k]); return e; }
  function send(cmd, arg) { try { window.alert('pm:' + cmd + (arg == null ? '' : ':' + arg)); } catch (e) { /* no Java */ } }
  function each(list, fn) { Array.prototype.forEach.call(list, fn); }
  function clamp(v, a, b) { return Math.max(a, Math.min(b, v)); }
  function uid() { return 'e' + Date.now().toString(36) + Math.floor(Math.random() * 1e6).toString(36); }
  function esc(s) { return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;'); }

  var ICON = {
    select: '<svg viewBox="0 0 24 24"><path d="M5 3l14 8-6 1.5L10 19z"/></svg>',
    hand: '<svg viewBox="0 0 24 24"><path d="M8 13V5.5a1.5 1.5 0 013 0V11m0-6.5a1.5 1.5 0 013 0V11m0-5a1.5 1.5 0 013 0v6.5m0-3a1.5 1.5 0 013 0V15a6 6 0 01-6 6h-1.5a6 6 0 01-5-2.7L4.6 15a1.6 1.6 0 012.6-1.8L8 14"/></svg>',
    text: '<svg viewBox="0 0 24 24"><path d="M5 6V4h14v2M12 4v16M9 20h6"/></svg>',
    sticky: '<svg viewBox="0 0 24 24"><path d="M4 4h16v10l-6 6H4z"/><path d="M14 20v-6h6"/></svg>',
    rect: '<svg viewBox="0 0 24 24"><rect x="3.5" y="5.5" width="17" height="13" rx="1.5"/></svg>',
    ellipse: '<svg viewBox="0 0 24 24"><ellipse cx="12" cy="12" rx="9" ry="7"/></svg>',
    round: '<svg viewBox="0 0 24 24"><rect x="3.5" y="5.5" width="17" height="13" rx="5"/></svg>',
    link: '<svg viewBox="0 0 24 24"><circle cx="5" cy="18" r="2"/><path d="M6.5 16.5C10 6 14 18 19 6"/><path d="M15 5.5l4.2.3.3 4.2"/></svg>',
    pen: '<svg viewBox="0 0 24 24"><path d="M4 20l1-4L16.5 4.5a2.1 2.1 0 013 3L8 19z"/><path d="M14.5 6.5l3 3"/></svg>',
    marker: '<svg viewBox="0 0 24 24"><path d="M9 15l-3 5h5l1.5-2.5"/><path d="M9 15l7.5-11 4 2.7-7 11.3z"/></svg>',
    eraser: '<svg viewBox="0 0 24 24"><path d="M8 20h12M5.5 15.5l9-9a2 2 0 012.8 0l2.2 2.2a2 2 0 010 2.8L12 19H8.5z"/><path d="M9.5 11.5l5 5"/></svg>',
    image: '<svg viewBox="0 0 24 24"><rect x="3.5" y="4.5" width="17" height="15" rx="2"/><circle cx="9" cy="10" r="1.8"/><path d="M20 16l-5-5-9 8.5"/></svg>',
    page: '<svg viewBox="0 0 24 24"><path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4M9 12h6M9 16h6"/></svg>',
    minus: '<svg viewBox="0 0 24 24"><path d="M6 12h12"/></svg>',
    plus: '<svg viewBox="0 0 24 24"><path d="M12 6v12M6 12h12"/></svg>',
    fit: '<svg viewBox="0 0 24 24"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/></svg>',
    lock: '<svg viewBox="0 0 24 24"><rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 018 0v3"/></svg>',
    unlock: '<svg viewBox="0 0 24 24"><rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 017.5-2"/></svg>',
    trash: '<svg viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"/></svg>',
    more: '<svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="1.3"/><circle cx="12" cy="12" r="1.3"/><circle cx="19" cy="12" r="1.3"/></svg>',
    copy: '<svg viewBox="0 0 24 24"><rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V5a1 1 0 00-1-1H5a1 1 0 00-1 1v10a1 1 0 001 1h3"/></svg>',
    cut: '<svg viewBox="0 0 24 24"><circle cx="6" cy="18" r="2.5"/><circle cx="18" cy="18" r="2.5"/><path d="M8 16L18 4M16 16L6 4"/></svg>',
    paste: '<svg viewBox="0 0 24 24"><rect x="5" y="4" width="14" height="17" rx="2"/><path d="M9 4V3h6v1M9 10h6M9 14h6"/></svg>',
    dup: '<svg viewBox="0 0 24 24"><rect x="4" y="4" width="11" height="11" rx="2"/><rect x="9" y="9" width="11" height="11" rx="2"/></svg>',
    edit: '<svg viewBox="0 0 24 24"><path d="M4 20h4L19 9l-4-4L4 16z"/></svg>',
    front: '<svg viewBox="0 0 24 24"><rect x="8" y="8" width="12" height="12" rx="1.5"/><path d="M4 16V5a1 1 0 011-1h11"/></svg>',
    align: '<svg viewBox="0 0 24 24"><path d="M4 4v16M8 7h12M8 12h7M8 17h10"/></svg>',
    zoom: '<svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="6"/><path d="M20 20l-4.5-4.5"/></svg>',
    grid: '<svg viewBox="0 0 24 24"><circle cx="6" cy="6" r=".8"/><circle cx="12" cy="6" r=".8"/><circle cx="18" cy="6" r=".8"/><circle cx="6" cy="12" r=".8"/><circle cx="12" cy="12" r=".8"/><circle cx="18" cy="12" r=".8"/><circle cx="6" cy="18" r=".8"/><circle cx="12" cy="18" r=".8"/><circle cx="18" cy="18" r=".8"/></svg>',
    label: '<svg viewBox="0 0 24 24"><path d="M4 6h16v9H9l-5 4z"/></svg>',
    list: '<svg viewBox="0 0 24 24"><circle cx="5" cy="7" r="1"/><circle cx="5" cy="12" r="1"/><circle cx="5" cy="17" r="1"/><path d="M9 7h11M9 12h11M9 17h11"/></svg>',
    olist: '<svg viewBox="0 0 24 24"><path d="M4 5h1.5v4M4 9h3M4 14.5c0-1 2.8-1 2.8 0S4 17 4 18h3M10 7h10M10 12h10M10 17h10"/></svg>',
    aleft: '<svg viewBox="0 0 24 24"><path d="M4 6h16M4 10h10M4 14h16M4 18h10"/></svg>',
    acenter: '<svg viewBox="0 0 24 24"><path d="M4 6h16M7 10h10M4 14h16M7 18h10"/></svg>',
    aright: '<svg viewBox="0 0 24 24"><path d="M4 6h16M10 10h10M4 14h16M10 18h10"/></svg>',
    hl: '<svg viewBox="0 0 24 24"><path d="M5 19h14" stroke-width="3"/><path d="M8 15l6-10 3 2-6 10H8z"/></svg>',
    tcolor: '<svg viewBox="0 0 24 24"><path d="M7 16L12 4l5 12M8.7 12h6.6"/><path d="M5 20h14" stroke-width="3"/></svg>',
    href: '<svg viewBox="0 0 24 24"><path d="M10 14a4 4 0 005.7 0l3-3a4 4 0 00-5.7-5.7l-1 1"/><path d="M14 10a4 4 0 00-5.7 0l-3 3a4 4 0 005.7 5.7l1-1"/></svg>',
    curve: '<svg viewBox="0 0 24 24"><path d="M4 19C4 9 20 15 20 5"/></svg>',
    straight: '<svg viewBox="0 0 24 24"><path d="M4 19L20 5"/></svg>',
    elbow: '<svg viewBox="0 0 24 24"><path d="M4 19h8V5h8"/></svg>',
    headEnd: '<svg viewBox="0 0 24 24"><path d="M3 12h17M15 7l5 5-5 5"/></svg>',
    headBoth: '<svg viewBox="0 0 24 24"><path d="M4 12h16M9 7l-5 5 5 5M15 7l5 5-5 5"/></svg>',
    headNone: '<svg viewBox="0 0 24 24"><path d="M4 12h16"/></svg>',
    dash: '<svg viewBox="0 0 24 24"><path d="M3 12h4M10 12h4M17 12h4"/></svg>',
    undo: '<svg viewBox="0 0 24 24"><path d="M9 14L4 9l5-5"/><path d="M4 9h11a5 5 0 010 10h-3"/></svg>'
  };

  // Strong colors (text, lines, drawings, borders) and the names the stored elements use
  var COLORS = [
    ['black', '#1d2127', 'Nero'], ['gray', '#868e96', 'Grigio'], ['red', '#e03131', 'Rosso'], ['orange', '#f76707', 'Arancione'],
    ['yellow', '#f5b400', 'Giallo'], ['green', '#2f9e44', 'Verde'], ['teal', '#0ca678', 'Verde acqua'], ['blue', '#1c7ed6', 'Blu'],
    ['purple', '#7048e8', 'Viola'], ['pink', '#d6336c', 'Rosa'], ['white', '#ffffff', 'Bianco']
  ];
  // What the swatch of a color looks like on each kind of element
  var SOFT = { yellow: '#fff1a8', orange: '#ffd8a8', red: '#ffc9c9', pink: '#fcc2d7', purple: '#e5dbff', blue: '#c5e3ff',
    teal: '#c3fae8', green: '#d3f9d8', gray: '#e9ecef', white: '#ffffff', black: '#2b2f36' };
  function strong(name) { for (var i = 0; i < COLORS.length; i++) if (COLORS[i][0] === name) return COLORS[i][1]; return null; }
  var HIGHLIGHTS = ['#fff3a3', '#ffd8a8', '#ffc9c9', '#d3f9d8', '#c5e3ff', '#e5dbff', 'transparent'];

  // ------------------------------------------------------------------ the page
  var app, viewport, world, els, links, overlay, dock, zoomBox, props, fmt, menu, hint, toast, tip, palette, labelBox;
  var cam = { x: 0, y: 0, z: 1 };
  var sel = [];                 // selected elements and connectors
  var tool = 'select', toolLock = false;
  var editing = null;           // element whose text is being written
  var grid = true, dark = false;
  var drag = null;              // what the mouse is doing
  var space = false;
  var mouse = { x: 200, y: 200, inside: false };   // screen
  var hist = [], hpos = -1, imgs = {}, imgCount = 0;
  var pendingPoint = null;      // where "Immagine..." / "Incolla" from a menu puts things
  var penColor = { pen: 'black', marker: 'yellow' };

  function build() {
    app = document.body;
    app.innerHTML = '';
    viewport = h('div'); viewport.id = 'pm-viewport'; viewport.className = 'grid';
    world = h('div'); world.id = 'pm-world';
    els = h('div'); els.id = 'pm-els';
    links = svgEl('svg', { id: 'pm-links' });
    world.appendChild(els); world.appendChild(links);
    viewport.appendChild(world);
    overlay = h('div'); overlay.id = 'pm-overlay';
    dock = h('div', 'pm-panel'); dock.id = 'pm-dock';
    zoomBox = h('div', 'pm-panel'); zoomBox.id = 'pm-zoom';
    props = h('div', 'pm-panel'); props.id = 'pm-props';
    fmt = h('div', 'pm-panel'); fmt.id = 'pm-fmt';
    menu = h('div', 'pm-panel pm-menu');
    palette = h('div', 'pm-panel pm-palette');
    labelBox = h('div', 'pm-panel'); labelBox.id = 'pm-label';
    hint = h('div'); hint.id = 'pm-hint';
    hint.innerHTML = '<b>Doppio clic</b> per scrivere &nbsp;·&nbsp; <b>tasto destro</b> per tutti gli strumenti<br>'
      + 'Spostati con due dita sul touchpad, la rotellina o <b>Spazio</b> + trascina &nbsp;·&nbsp; <b>Ctrl</b> + rotellina per lo zoom';
    toast = h('div'); toast.id = 'pm-toast';
    tip = h('div', 'pm-tip');
    [viewport, overlay, dock, zoomBox, props, fmt, palette, labelBox, menu, hint, toast, tip].forEach(function (e) { app.appendChild(e); });
    buildDock();
    buildZoom();
    // els keeps its elements in the stored order; the connectors svg stays above them
  }

  function buildDock() {
    var tools = [
      ['select', 'Seleziona', 'V'], ['hand', 'Mano: sposta la lavagna', 'H'], null,
      ['text', 'Testo', 'T'], ['sticky', 'Nota adesiva', 'S'], ['rect', 'Rettangolo', 'R'], ['ellipse', 'Ellisse', 'O'],
      ['link', 'Connettore: collega due elementi', 'C'], null,
      ['pen', 'Penna', 'P'], ['marker', 'Evidenziatore: sottolinea e marca', 'M'], ['eraser', 'Gomma: cancella i tratti', 'E'], null,
      ['image', 'Immagine', 'I']
    ];
    tools.forEach(function (t) {
      if (!t) { dock.appendChild(h('div', 'pm-sep')); return; }
      var b = button(ICON[t[0]], t[1], t[2], function () {
        if (t[0] === 'image') { pendingPoint = null; send('image'); return; }
        setTool(t[0]);
      });
      b.setAttribute('data-tool', t[0]);
      b.addEventListener('dblclick', function () { if (t[0] !== 'image') { setTool(t[0]); toolLock = true; showToast('Strumento bloccato: Esc per tornare alla selezione'); } });
      dock.appendChild(b);
    });
  }

  function buildZoom() {
    zoomBox.appendChild(button(ICON.minus, 'Riduci', 'Ctrl −', function () { zoomSmooth(goalFrom().z / 1.2); }, 'small'));
    var pct = h('button', 'pm-btn small pct', '100%');
    pct.addEventListener('click', function (e) {
      var r = pct.getBoundingClientRect();
      openMenu([
        { label: 'Adatta alla vista', key: 'Maiusc+1', icon: ICON.fit, run: fitAll },
        { label: 'Zoom sulla selezione', key: 'Maiusc+2', icon: ICON.zoom, run: fitSelection, disabled: !sel.length },
        { sep: true },
        { label: '50%', run: function () { zoomSmooth(0.5); } }, { label: '100%', key: 'Ctrl+0', run: function () { zoomSmooth(1); } },
        { label: '200%', run: function () { zoomSmooth(2); } }
      ], r.left, r.top, true);
      e.stopPropagation();
    });
    tipFor(pct, 'Livello di zoom', '');
    zoomBox.appendChild(pct);
    zoomBox.appendChild(button(ICON.plus, 'Ingrandisci', 'Ctrl +', function () { zoomSmooth(goalFrom().z * 1.2); }, 'small'));
    zoomBox.appendChild(h('div', 'pm-sep'));
    zoomBox.appendChild(button(ICON.fit, 'Adatta alla vista', 'Maiusc+1', fitAll, 'small'));
  }

  function button(icon, title, key, run, extra) {
    var b = h('button', 'pm-btn' + (extra ? ' ' + extra : ''), icon);
    b.addEventListener('mousedown', function (e) { e.preventDefault(); e.stopPropagation(); });
    b.addEventListener('click', function (e) { e.stopPropagation(); hideTip(); closeMenu(); run(e, b); });
    tipFor(b, title, key);
    return b;
  }

  var tipTimer = null;
  function tipFor(node, title, key) {
    if (!title) return;
    node.addEventListener('mouseenter', function () {
      clearTimeout(tipTimer);
      tipTimer = setTimeout(function () {
        tip.innerHTML = esc(title) + (key ? '<kbd>' + esc(key) + '</kbd>' : '');
        var r = node.getBoundingClientRect();
        tip.style.left = '0px'; tip.style.top = '0px'; tip.classList.add('show');
        var w = tip.offsetWidth, top = r.top - tip.offsetHeight - 8;
        if (top < 4) top = r.bottom + 8;
        tip.style.left = clamp(r.left + r.width / 2 - w / 2, 4, innerWidth - w - 4) + 'px';
        tip.style.top = top + 'px';
      }, 450);
    });
    node.addEventListener('mouseleave', hideTip);
  }
  function hideTip() { clearTimeout(tipTimer); tip.classList.remove('show'); }

  var toastTimer = null;
  function showToast(text) {
    toast.textContent = text; toast.classList.add('show');
    clearTimeout(toastTimer); toastTimer = setTimeout(function () { toast.classList.remove('show'); }, 2200);
  }

  // ------------------------------------------------------------------ camera
  function applyCam() {
    world.style.transform = 'translate(' + cam.x + 'px,' + cam.y + 'px) scale(' + cam.z + ')';
    var g = 24 * cam.z;
    while (g < 12) g *= 2;
    viewport.style.backgroundSize = g + 'px ' + g + 'px';
    viewport.style.backgroundPosition = cam.x + 'px ' + cam.y + 'px';
    var pct = zoomBox.querySelector('.pct');
    if (pct) pct.textContent = Math.round(cam.z * 100) + '%';
    renderOverlay();
  }
  // Smooth movement: scrolling, pinching and zooming set where the view should go and the view glides
  // there over a few frames. Steps that arrive separately (a touchpad sends the horizontal and the
  // vertical part of a diagonal swipe as different events) become one fluid movement.
  var goal = null, frame = 0, lastFrame = 0;
  function goalFrom() { return goal || { x: cam.x, y: cam.y, z: cam.z }; }
  function glide() { if (!frame) { lastFrame = 0; frame = requestAnimationFrame(step); } }
  function step(now) {
    frame = 0;
    if (!goal) return;
    var dt = lastFrame ? Math.min(now - lastFrame, 50) : 16.7; lastFrame = now;
    var k = 1 - Math.pow(1 - 0.22, dt / 16.7);
    // x, y and zoom move together in a straight line: the point under the pointer stays put while zooming
    cam.x += (goal.x - cam.x) * k; cam.y += (goal.y - cam.y) * k; cam.z += (goal.z - cam.z) * k;
    if (Math.abs(goal.x - cam.x) < .25 && Math.abs(goal.y - cam.y) < .25 && Math.abs(goal.z - cam.z) < .0004) { cam.x = goal.x; cam.y = goal.y; cam.z = goal.z; goal = null; }
    applyCam();
    if (goal) frame = requestAnimationFrame(function (t) { step(t); });
  }
  function stopGlide() { goal = null; }
  function panBy(dx, dy) { var g = goalFrom(); g.x -= dx; g.y -= dy; goal = g; glide(); }
  function zoomSmooth(z, sx, sy) {
    var g = goalFrom();
    z = clamp(z, 0.1, 4);
    if (sx == null) { sx = innerWidth / 2; sy = innerHeight / 2; }
    var wx = (sx - g.x) / g.z, wy = (sy - g.y) / g.z;
    goal = { z: z, x: sx - wx * z, y: sy - wy * z };
    glide();
  }
  function toWorld(sx, sy) { return { x: (sx - cam.x) / cam.z, y: (sy - cam.y) / cam.z }; }
  function toScreen(wx, wy) { return { x: wx * cam.z + cam.x, y: wy * cam.z + cam.y }; }
  function zoomAt(z, sx, sy) {
    stopGlide();
    z = clamp(z, 0.1, 4);
    if (sx == null) { sx = innerWidth / 2; sy = innerHeight / 2; }
    var w = toWorld(sx, sy);
    cam.z = z; cam.x = sx - w.x * z; cam.y = sy - w.y * z;
    applyCam();
  }
  B.zoomBy = function (f, sx, sy) { zoomSmooth(goalFrom().z * f, sx, sy); };
  function viewRect(r, maxZ) {
    if (!r) { goal = { x: innerWidth / 2, y: innerHeight / 2, z: 1 }; glide(); return; }
    var pad = 80, availW = innerWidth - 2 * pad, availH = innerHeight - 2 * pad - 50;
    var z = clamp(Math.min(availW / Math.max(r.w, 1), availH / Math.max(r.h, 1)), 0.1, maxZ || 1);
    goal = { z: z, x: innerWidth / 2 - (r.x + r.w / 2) * z, y: (innerHeight - 50) / 2 - (r.y + r.h / 2) * z };
    glide();
  }
  function fitAll() { viewRect(contentRect(allItems()), 1); }
  function fitSelection() { if (sel.length) viewRect(contentRect(sel), 2); }

  // ------------------------------------------------------------------ elements
  function allEls() { return Array.prototype.slice.call(els.children); }
  function allLinks() { return Array.prototype.slice.call(links.querySelectorAll('.pm-link')); }
  function allItems() { return allEls().concat(allLinks()); }
  function isLink(n) { return n && n.classList && n.classList.contains('pm-link'); }
  function byId(id) { var n = document.getElementById(id); return n && (n.parentNode === els || isLink(n)) ? n : null; }
  function typeOf(el) { return el.getAttribute('data-type'); }
  function hasText(el) { return /^(text|sticky|shape|page)$/.test(typeOf(el)); }
  function locked(el) { return el.hasAttribute('data-lock'); }
  function rectOf(el) {
    if (isLink(el)) { var b = el.querySelector('.pm-lp').getBBox(); return { x: b.x, y: b.y, w: b.width, h: b.height }; }
    // drawings are svg: no offsetWidth
    if (el.namespaceURI === 'http://www.w3.org/2000/svg')
      return { x: parseFloat(el.style.left) || 0, y: parseFloat(el.style.top) || 0, w: parseFloat(el.style.width) || 1, h: parseFloat(el.style.height) || 1 };
    return { x: parseFloat(el.style.left) || 0, y: parseFloat(el.style.top) || 0, w: el.offsetWidth, h: el.offsetHeight };
  }
  function contentRect(list) {
    if (!list.length) return null;
    var x1 = Infinity, y1 = Infinity, x2 = -Infinity, y2 = -Infinity;
    list.forEach(function (n) { var r = rectOf(n); x1 = Math.min(x1, r.x); y1 = Math.min(y1, r.y); x2 = Math.max(x2, r.x + r.w); y2 = Math.max(y2, r.y + r.h); });
    return { x: x1, y: y1, w: x2 - x1, h: y2 - y1 };
  }
  function place(el, x, y, w, hgt) {
    el.style.left = Math.round(x) + 'px'; el.style.top = Math.round(y) + 'px';
    if (w != null) el.style.width = Math.round(w) + 'px';
    if (hgt != null) {
      if (typeOf(el) === 'sticky') el.style.minHeight = Math.round(hgt) + 'px';
      else el.style.height = Math.round(hgt) + 'px';
    }
  }

  function make(type, x, y, opts) {
    opts = opts || {};
    var el = h('div', 'pm-el pm-' + type);
    el.id = uid();
    el.setAttribute('data-type', type);
    var c = null;
    if (hasTextType(type)) { c = h('div', 'pm-c', opts.html || ''); el.appendChild(c); }
    if (type === 'text') { if (opts.width) el.style.width = opts.width + 'px'; else el.setAttribute('data-auto', ''); }
    if (type === 'sticky') { el.setAttribute('data-color', opts.color || 'yellow'); el.style.width = '220px'; el.style.minHeight = '220px'; }
    if (type === 'shape') { el.setAttribute('data-shape', opts.shape || 'rect'); if (opts.color) el.setAttribute('data-color', opts.color); }
    if (type === 'page') el.style.width = (opts.width || 820) + 'px';
    if (opts.size) el.setAttribute('data-size', opts.size);
    els.appendChild(el);
    var w = opts.w, hh = opts.h;
    if (type === 'shape') { w = w || 200; hh = hh || (opts.shape === 'ellipse' ? 140 : 120); }
    place(el, x, y, type === 'shape' ? w : null, type === 'shape' ? hh : null);
    return el;
  }
  function hasTextType(t) { return /^(text|sticky|shape|page)$/.test(t); }

  function makeImage(src, x, y, done) {
    var im = new Image();
    im.onload = function () {
      var w = im.naturalWidth || 300, hh = im.naturalHeight || 200, max = 560;
      if (w > max) { hh = hh * max / w; w = max; }
      var el = h('div', 'pm-el pm-image');
      el.id = uid(); el.setAttribute('data-type', 'image');
      var img = document.createElement('img'); img.src = src; img.setAttribute('alt', '');
      el.appendChild(img);
      els.appendChild(el);
      place(el, x, y, w, hh);
      done(el);
    };
    im.onerror = function () { done(null); };
    im.src = src;
  }

  // ------------------------------------------------------------------ connectors
  function makeLink(a, b, opts) {
    opts = opts || {};
    var g = svgEl('g', { 'class': 'pm-link', id: uid(), 'data-a': a, 'data-b': b, 'data-route': opts.route || 'curve', 'data-head': opts.head || 'end' });
    if (opts.color) g.setAttribute('data-color', opts.color);
    if (opts.width) g.setAttribute('data-w', opts.width);
    if (opts.dash) g.setAttribute('data-dash', '');
    g.appendChild(svgEl('path', { 'class': 'pm-hit', 'stroke-width': '16' }));
    g.appendChild(svgEl('path', { 'class': 'pm-lp' }));
    links.appendChild(g);
    route(g);
    return g;
  }
  function endOf(spec) {
    if (!spec) return null;
    if (spec.indexOf(',') > 0) { var p = spec.split(','); return { x: +p[0], y: +p[1], el: null }; }
    var el = byId(spec);
    return el ? { el: el, r: rectOf(el) } : null;
  }
  function center(e) { return e.el ? { x: e.r.x + e.r.w / 2, y: e.r.y + e.r.h / 2 } : { x: e.x, y: e.y }; }
  // The side of an element facing the other end: the middle of that side and the way out of it
  function anchor(e, toward) {
    if (!e.el) {
      var dx = toward.x - e.x, dy = toward.y - e.y, d = Math.sqrt(dx * dx + dy * dy) || 1;
      return { x: e.x, y: e.y, nx: dx / d, ny: dy / d, free: true };
    }
    var r = e.r, c = center(e), ddx = (toward.x - c.x) / Math.max(r.w, 1), ddy = (toward.y - c.y) / Math.max(r.h, 1);
    if (Math.abs(ddx) > Math.abs(ddy)) return ddx > 0 ? { x: r.x + r.w, y: c.y, nx: 1, ny: 0 } : { x: r.x, y: c.y, nx: -1, ny: 0 };
    return ddy > 0 ? { x: c.x, y: r.y + r.h, nx: 0, ny: 1 } : { x: c.x, y: r.y, nx: 0, ny: -1 };
  }
  function route(g) {
    var A = endOf(g.getAttribute('data-a')), Bn = endOf(g.getAttribute('data-b'));
    if (!A || !Bn) { g.parentNode && g.parentNode.removeChild(g); return; }
    var p1 = anchor(A, center(Bn)), p2 = anchor(Bn, center(A));
    var kind = g.getAttribute('data-route'), d, t1, t2, mid;
    if (kind === 'straight') {
      d = 'M' + p1.x + ' ' + p1.y + 'L' + p2.x + ' ' + p2.y;
      t1 = { x: p2.x - p1.x, y: p2.y - p1.y }; t2 = { x: p1.x - p2.x, y: p1.y - p2.y };
      mid = { x: (p1.x + p2.x) / 2, y: (p1.y + p2.y) / 2 };
    } else if (kind === 'elbow') {
      var pts = elbow(p1, p2);
      d = 'M' + pts.map(function (p) { return p.x + ' ' + p.y; }).join('L');
      var n = pts.length;
      t1 = { x: pts[n - 1].x - pts[n - 2].x, y: pts[n - 1].y - pts[n - 2].y };
      t2 = { x: pts[0].x - pts[1].x, y: pts[0].y - pts[1].y };
      mid = pts[Math.floor(n / 2)];
      if (n % 2 === 0) mid = { x: (pts[n / 2 - 1].x + pts[n / 2].x) / 2, y: (pts[n / 2 - 1].y + pts[n / 2].y) / 2 };
    } else {
      var dist = Math.sqrt(Math.pow(p2.x - p1.x, 2) + Math.pow(p2.y - p1.y, 2)), k = Math.max(30, dist * 0.42);
      var c1 = { x: p1.x + p1.nx * k, y: p1.y + p1.ny * k }, c2 = { x: p2.x + p2.nx * k, y: p2.y + p2.ny * k };
      d = 'M' + p1.x + ' ' + p1.y + 'C' + c1.x + ' ' + c1.y + ' ' + c2.x + ' ' + c2.y + ' ' + p2.x + ' ' + p2.y;
      t1 = { x: p2.x - c2.x, y: p2.y - c2.y }; t2 = { x: p1.x - c1.x, y: p1.y - c1.y };
      mid = { x: .125 * p1.x + .375 * c1.x + .375 * c2.x + .125 * p2.x, y: .125 * p1.y + .375 * c1.y + .375 * c2.y + .125 * p2.y };
    }
    var color = strong(g.getAttribute('data-color')) || '#5b6472', width = +(g.getAttribute('data-w') || 2);
    var lp = g.querySelector('.pm-lp'), hit = g.querySelector('.pm-hit');
    lp.setAttribute('d', d); hit.setAttribute('d', d);
    lp.setAttribute('stroke', color); lp.setAttribute('stroke-width', width);
    if (g.hasAttribute('data-dash')) lp.setAttribute('stroke-dasharray', (width * 3) + ' ' + (width * 2.5)); else lp.removeAttribute('stroke-dasharray');
    each(g.querySelectorAll('.pm-head'), function (n) { g.removeChild(n); });
    var head = g.getAttribute('data-head');
    if (head === 'end' || head === 'both') g.appendChild(arrow(p2, t1, color, width));
    if (head === 'both') g.appendChild(arrow(p1, t2, color, width));
    // label
    var text = g.querySelector('.pm-lt'), bg = g.querySelector('.pm-lbg'), label = g.getAttribute('data-label');
    if (label) {
      if (!text) { bg = svgEl('rect', { 'class': 'pm-lbg', rx: 4 }); text = svgEl('text', { 'class': 'pm-lt', 'text-anchor': 'middle', 'dominant-baseline': 'central' }); g.appendChild(bg); g.appendChild(text); }
      else { g.appendChild(bg); g.appendChild(text); }
      text.textContent = label; text.setAttribute('x', mid.x); text.setAttribute('y', mid.y);
      var bb = text.getBBox();
      bg.setAttribute('x', bb.x - 6); bg.setAttribute('y', bb.y - 3); bg.setAttribute('width', bb.width + 12); bg.setAttribute('height', bb.height + 6);
    } else { if (text) g.removeChild(text); if (bg) g.removeChild(bg); }
    g.__mid = mid;
  }
  function elbow(p1, p2) {
    var out = 24, a = { x: p1.x + p1.nx * out, y: p1.y + p1.ny * out }, b = { x: p2.x + p2.nx * out, y: p2.y + p2.ny * out };
    var pts = [{ x: p1.x, y: p1.y }];
    var h1 = Math.abs(p1.nx) > 0, h2 = Math.abs(p2.nx) > 0;
    if (p1.free) { a = { x: p1.x, y: p1.y }; h1 = !h2; }
    if (p2.free) { b = { x: p2.x, y: p2.y }; h2 = h1; }
    if (!p1.free) pts.push(a);
    if (h1 && h2) { var mx = (a.x + b.x) / 2; pts.push({ x: mx, y: a.y }, { x: mx, y: b.y }); }
    else if (!h1 && !h2) { var my = (a.y + b.y) / 2; pts.push({ x: a.x, y: my }, { x: b.x, y: my }); }
    else if (h1) pts.push({ x: b.x, y: a.y });
    else pts.push({ x: a.x, y: b.y });
    if (!p2.free) pts.push(b);
    pts.push({ x: p2.x, y: p2.y });
    // drop points that repeat
    return pts.filter(function (p, i) { return i === 0 || Math.abs(p.x - pts[i - 1].x) > .5 || Math.abs(p.y - pts[i - 1].y) > .5; });
  }
  function arrow(tip, dir, color, width) {
    var d = Math.sqrt(dir.x * dir.x + dir.y * dir.y) || 1, ux = dir.x / d, uy = dir.y / d, s = 7 + width * 2.2;
    var bx = tip.x - ux * s, by = tip.y - uy * s, px = -uy * s * .55, py = ux * s * .55;
    return svgEl('path', { 'class': 'pm-head', d: 'M' + tip.x + ' ' + tip.y + 'L' + (bx + px) + ' ' + (by + py) + 'L' + (bx - px) + ' ' + (by - py) + 'Z',
      fill: color, stroke: color, 'stroke-width': 1, 'stroke-linejoin': 'round' });
  }
  function routeAll() { allLinks().forEach(route); }
  function linksOf(el) { return allLinks().filter(function (g) { return g.getAttribute('data-a') === el.id || g.getAttribute('data-b') === el.id; }); }

  // ------------------------------------------------------------------ drawings
  function smooth(pts) {
    if (pts.length < 2) return 'M' + pts[0].x + ' ' + pts[0].y + 'l0.01 0';
    var d = 'M' + pts[0].x.toFixed(1) + ' ' + pts[0].y.toFixed(1);
    for (var i = 1; i < pts.length - 1; i++) {
      var mx = (pts[i].x + pts[i + 1].x) / 2, my = (pts[i].y + pts[i + 1].y) / 2;
      d += 'Q' + pts[i].x.toFixed(1) + ' ' + pts[i].y.toFixed(1) + ' ' + mx.toFixed(1) + ' ' + my.toFixed(1);
    }
    var l = pts[pts.length - 1];
    return d + 'L' + l.x.toFixed(1) + ' ' + l.y.toFixed(1);
  }
  function makeDrawing(pts, kind) {
    var x1 = Infinity, y1 = Infinity, x2 = -Infinity, y2 = -Infinity;
    pts.forEach(function (p) { x1 = Math.min(x1, p.x); y1 = Math.min(y1, p.y); x2 = Math.max(x2, p.x); y2 = Math.max(y2, p.y); });
    var w = Math.max(x2 - x1, 1), hh = Math.max(y2 - y1, 1);
    var local = pts.map(function (p) { return { x: p.x - x1, y: p.y - y1 }; });
    var colorName = penColor[kind], color = strong(colorName), width = kind === 'marker' ? 18 : 3;
    var svg = svgEl('svg', { 'class': 'pm-el pm-draw', viewBox: '0 0 ' + w.toFixed(1) + ' ' + hh.toFixed(1), preserveAspectRatio: 'none', 'data-type': 'draw', id: uid() });
    if (colorName !== 'black' || kind === 'marker') svg.setAttribute('data-color', colorName);
    if (kind === 'marker') svg.setAttribute('data-kind', 'marker');
    var d = smooth(local);
    svg.appendChild(svgEl('path', { 'class': 'pm-dhit', d: d, 'stroke-width': width + 12 }));
    var p = svgEl('path', { 'class': 'pm-dp', d: d, stroke: color, 'stroke-width': width });
    if (kind === 'marker') p.setAttribute('stroke-opacity', '0.42');
    svg.appendChild(p);
    els.appendChild(svg);
    svg.style.left = x1 + 'px'; svg.style.top = y1 + 'px'; svg.style.width = w + 'px'; svg.style.height = hh + 'px';
    return svg;
  }

  // ------------------------------------------------------------------ history
  function registerImages() {
    each(els.querySelectorAll('img'), function (img) {
      var src = img.getAttribute('src') || '';
      var key = img.getAttribute('data-img');
      if (key && imgs[key] === src) return;
      if (!/^data:/.test(src)) return;
      key = 'i' + (++imgCount); imgs[key] = src; img.setAttribute('data-img', key);
    });
  }
  function snapshot() {
    registerImages();
    return els.innerHTML.replace(/ src="data:[^"]*"/g, '') + '\u0001' + links.innerHTML;
  }
  function restore(s) {
    var p = s.split('\u0001');
    els.innerHTML = p[0]; links.innerHTML = p[1] || '';
    each(els.querySelectorAll('img[data-img]'), function (img) { var src = imgs[img.getAttribute('data-img')]; if (src) img.setAttribute('src', src); });
    sel = []; editing = null;
    each(els.querySelectorAll('.editing,.hover'), function (n) { n.classList.remove('editing'); n.classList.remove('hover'); });
    each(els.querySelectorAll('[contenteditable]'), function (n) { n.removeAttribute('contenteditable'); });
    routeAll(); renderOverlay(); updateHint();
  }
  function commit() {
    var s = snapshot();
    if (hpos >= 0 && hist[hpos] === s) return;
    hist = hist.slice(0, hpos + 1); hist.push(s);
    if (hist.length > 200) hist.shift();
    hpos = hist.length - 1;
    changed();
  }
  function changed() { B.version++; updateHint(); send('changed'); }
  B.undo = function () { if (editing) stopEditing(); if (hpos > 0) { hpos--; restore(hist[hpos]); changed(); } else showToast('Niente da annullare'); };
  B.redo = function () { if (editing) stopEditing(); if (hpos < hist.length - 1) { hpos++; restore(hist[hpos]); changed(); } };

  // ------------------------------------------------------------------ selection
  function setSel(list) {
    each(document.querySelectorAll('.pm-link.sel'), function (g) { g.classList.remove('sel'); });
    sel = list.filter(function (n) { return n && n.parentNode; });
    sel.forEach(function (n) { if (isLink(n)) n.classList.add('sel'); });
    closePalette();
    renderOverlay();
  }
  function selectAll() { setSel(allItems()); }

  function renderOverlay() {
    if (!overlay) return;
    overlay.innerHTML = '';
    var only = sel.length === 1 ? sel[0] : null;
    if (sel.length) {
      sel.forEach(function (n) {
        if (isLink(n)) return;
        var r = rectOf(n), a = toScreen(r.x, r.y);
        var box = h('div', 'pm-box' + (sel.length > 1 ? ' multi' : '') + (locked(n) ? ' locked' : ''));
        box.style.left = (a.x - 1) + 'px'; box.style.top = (a.y - 1) + 'px';
        box.style.width = (r.w * cam.z + 2) + 'px'; box.style.height = (r.h * cam.z + 2) + 'px';
        overlay.appendChild(box);
      });
      if (sel.length > 1) {
        var all = contentRect(sel.filter(function (n) { return !isLink(n); }));
        if (all) {
          var s = toScreen(all.x, all.y), big = h('div', 'pm-box');
          big.style.left = (s.x - 4) + 'px'; big.style.top = (s.y - 4) + 'px';
          big.style.width = (all.w * cam.z + 8) + 'px'; big.style.height = (all.h * cam.z + 8) + 'px';
          overlay.appendChild(big);
        }
      }
      if (only && !isLink(only) && !locked(only) && editing !== only) handles(only);
      if (only && isLink(only)) linkEnds(only);
    }
    if (drag && drag.guides) drag.guides.forEach(function (g) { overlay.appendChild(g); });
    if (drag && drag.marquee) overlay.appendChild(drag.marquee);
    if (drag && drag.sizeTag) overlay.appendChild(drag.sizeTag);
    if (hoverEl && !drag && tool === 'select' && !editing && hoverEl.parentNode && typeOf(hoverEl) !== 'draw') dots(hoverEl);
    renderProps();
    renderFmt();
  }
  function handles(el) {
    var r = rectOf(el), t = typeOf(el), only = (t === 'text' || t === 'page') ? ['e', 'w', 'ne', 'se', 'sw', 'nw'] : ['n', 'e', 's', 'w', 'ne', 'se', 'sw', 'nw'];
    only.forEach(function (k) {
      var x = r.x + (k.indexOf('w') >= 0 ? 0 : k.indexOf('e') >= 0 ? r.w : r.w / 2);
      var y = r.y + (k.indexOf('n') >= 0 ? 0 : k.indexOf('s') >= 0 ? r.h : r.h / 2);
      var p = toScreen(x, y), hd = h('div', 'pm-handle');
      hd.setAttribute('data-h', k); hd.style.left = p.x + 'px'; hd.style.top = p.y + 'px';
      hd.addEventListener('mousedown', function (e) { if (e.button !== 0) return; e.preventDefault(); e.stopPropagation(); startResize(el, k, e); });
      overlay.appendChild(hd);
    });
  }
  // The four dots to pull a connector out of an element
  function dots(el) {
    var r = rectOf(el), off = 14 / cam.z;
    [[r.x + r.w / 2, r.y - off], [r.x + r.w + off, r.y + r.h / 2], [r.x + r.w / 2, r.y + r.h + off], [r.x - off, r.y + r.h / 2]].forEach(function (pt) {
      var p = toScreen(pt[0], pt[1]), d = h('div', 'pm-dot');
      d.style.left = p.x + 'px'; d.style.top = p.y + 'px';
      d.addEventListener('mousedown', function (e) { if (e.button !== 0) return; e.preventDefault(); e.stopPropagation(); startLink(el.id, e); });
      d.addEventListener('mouseenter', function () { overDot = true; });
      d.addEventListener('mouseleave', function () { overDot = false; });
      tipFor(d, 'Trascina per collegare', '');
      overlay.appendChild(d);
    });
  }
  var overDot = false;
  function linkEnds(g) {
    var lp = g.querySelector('.pm-lp'), len = lp.getTotalLength();
    [['a', lp.getPointAtLength(0)], ['b', lp.getPointAtLength(len)]].forEach(function (pair) {
      var p = toScreen(pair[1].x, pair[1].y), d = h('div', 'pm-end');
      d.style.left = p.x + 'px'; d.style.top = p.y + 'px';
      d.addEventListener('mousedown', function (e) { if (e.button !== 0) return; e.preventDefault(); e.stopPropagation(); startEndDrag(g, pair[0], e); });
      tipFor(d, 'Trascina su un altro elemento per ricollegare', '');
      overlay.appendChild(d);
    });
  }

  // ------------------------------------------------------------------ tools
  function setTool(t, keepWriting) {
    if (editing && !keepWriting) stopEditing();
    tool = t; toolLock = false;
    each(dock.querySelectorAll('[data-tool]'), function (b) { b.classList.toggle('on', b.getAttribute('data-tool') === t); });
    viewport.className = (grid ? 'grid ' : '') + 't-' + ({ hand: 'hand', select: 'select', pen: 'draw', marker: 'draw', eraser: 'erase' }[t] || 'create');
    if (t === 'pen' || t === 'marker') openPenPalette(t);
    else closePalette();
    if (t !== 'select') setSel([]);
    if (t === 'select' && keepWriting) return;
    renderOverlay();
  }
  // back to selecting after making something (what was just made stays in writing mode)
  function doneWithTool() { if (!toolLock) setTool('select', true); }

  // ------------------------------------------------------------------ mouse
  var hoverEl = null;
  function itemAt(target) {
    if (!target || !target.closest) return null;
    var g = target.closest('.pm-link'); if (g) return g;
    var e = target.closest('.pm-el');
    return e && e.parentNode === els ? e : null;
  }

  function onDown(e) {
    closeMenu(); hideTip();
    if (labelBox.classList.contains('show') && !labelBox.contains(e.target)) finishLabel(true);
    if (e.button === 2) return;
    var item = itemAt(e.target);
    if (editing && item === editing) return;            // writing: the mouse selects text
    if (editing) stopEditing();
    closePalette(true);
    var p = toWorld(e.clientX, e.clientY);
    if (e.button === 1 || (e.button === 0 && (space || tool === 'hand'))) { startPan(e); e.preventDefault(); return; }
    if (e.button !== 0) return;
    e.preventDefault();
    if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
    if (tool === 'select') {
      if (item) {
        if (e.shiftKey) { setSel(sel.indexOf(item) >= 0 ? sel.filter(function (n) { return n !== item; }) : sel.concat([item])); return; }
        if (sel.indexOf(item) < 0) setSel([item]);
        if (isLink(item)) { startMove(e, p); return; }
        if (e.altKey) duplicateSel(0);                   // Alt + drag: drags a copy
        startMove(e, p);
      } else startMarquee(e, p);
      return;
    }
    if (tool === 'eraser') {
      drag = { kind: 'erase', removed: 0, move: function (ev) { eraseAt(ev); }, up: function () { if (this.removed) commit(); } };
      eraseAt(e); return;
    }
    if (tool === 'pen' || tool === 'marker') { startDraw(e, p); return; }
    if (tool === 'link') { startLink(item && !isLink(item) ? item.id : Math.round(p.x) + ',' + Math.round(p.y), e); return; }
    startCreate(e, p);
  }

  function onMove(e) {
    mouse.x = e.clientX; mouse.y = e.clientY;
    if (!drag) {
      if (tool !== 'select' || editing) { if (hoverEl) { hoverEl.classList.remove('hover'); hoverEl = null; } return; }
      var item = itemAt(e.target);
      if (overDot) return;
      if (item && isLink(item)) item = null;
      if (item !== hoverEl && !(item === null && nearHover(e))) {
        if (hoverEl) hoverEl.classList.remove('hover');
        hoverEl = item;
        if (hoverEl && sel.indexOf(hoverEl) < 0) hoverEl.classList.add('hover');
        renderOverlay();
      }
      return;
    }
    drag.move(e);
  }
  // The dots sit just outside the element: moving to them does not lose the element
  function nearHover(e) {
    if (!hoverEl) return false;
    var r = rectOf(hoverEl), p = toWorld(e.clientX, e.clientY), m = 26 / cam.z;
    return p.x > r.x - m && p.x < r.x + r.w + m && p.y > r.y - m && p.y < r.y + r.h + m;
  }
  function onUp(e) {
    if (!drag) return;
    var d = drag; drag = null;
    viewport.classList.remove('panning');
    if (d.up) d.up(e);
    renderOverlay();
  }

  function startPan(e) {
    var sx = e.clientX, sy = e.clientY, cx = cam.x, cy = cam.y;
    viewport.classList.add('panning');
    stopGlide();
    var pending = false;
    drag = { kind: 'pan', move: function (ev) {
      cam.x = cx + ev.clientX - sx; cam.y = cy + ev.clientY - sy;
      if (!pending) { pending = true; requestAnimationFrame(function () { pending = false; applyCam(); }); }
    } };
  }

  function startMarquee(e, p) {
    var m = h('div', 'pm-marquee'), base = e.shiftKey ? sel.slice() : [];
    setSel(base);
    drag = { kind: 'marquee', marquee: m, move: function (ev) {
      var q = toWorld(ev.clientX, ev.clientY);
      var x1 = Math.min(p.x, q.x), y1 = Math.min(p.y, q.y), x2 = Math.max(p.x, q.x), y2 = Math.max(p.y, q.y);
      var a = toScreen(x1, y1);
      m.style.left = a.x + 'px'; m.style.top = a.y + 'px'; m.style.width = (x2 - x1) * cam.z + 'px'; m.style.height = (y2 - y1) * cam.z + 'px';
      var hit = allEls().filter(function (n) { var r = rectOf(n); return r.x < x2 && r.x + r.w > x1 && r.y < y2 && r.y + r.h > y1; });
      allLinks().forEach(function (g) { if (g.__mid && g.__mid.x > x1 && g.__mid.x < x2 && g.__mid.y > y1 && g.__mid.y < y2) hit.push(g); });
      sel = base.concat(hit.filter(function (n) { return base.indexOf(n) < 0; }));
      each(document.querySelectorAll('.pm-link'), function (g) { g.classList.toggle('sel', sel.indexOf(g) >= 0); });
      renderOverlay();
    }, up: function () { renderOverlay(); } };
  }

  function startMove(e, p) {
    var moving = sel.filter(function (n) { return !isLink(n) && !locked(n); });
    // free ends of selected connectors move with the selection
    var freeEnds = [];
    sel.filter(isLink).forEach(function (g) {
      ['a', 'b'].forEach(function (k) { var v = g.getAttribute('data-' + k); if (v.indexOf(',') > 0) { var q = v.split(','); freeEnds.push({ g: g, k: k, x: +q[0], y: +q[1] }); } });
    });
    var start = moving.map(function (n) { var r = rectOf(n); return { n: n, x: r.x, y: r.y }; });
    var box = contentRect(moving), others = allEls().filter(function (n) { return moving.indexOf(n) < 0; }).map(rectOf);
    var moved = false, sx = e.clientX, sy = e.clientY;
    var affected = [];
    allLinks().forEach(function (g) { if (moving.some(function (n) { return g.getAttribute('data-a') === n.id || g.getAttribute('data-b') === n.id; })) affected.push(g); });
    freeEnds.forEach(function (f) { if (affected.indexOf(f.g) < 0) affected.push(f.g); });
    drag = { kind: 'move', guides: [], move: function (ev) {
      var dx = (ev.clientX - sx) / cam.z, dy = (ev.clientY - sy) / cam.z;
      if (!moved && Math.abs(ev.clientX - sx) + Math.abs(ev.clientY - sy) < 3) return;
      moved = true;
      if (ev.shiftKey) { if (Math.abs(dx) > Math.abs(dy)) dy = 0; else dx = 0; }
      drag.guides = [];
      if (box && !ev.altKey) { var s = snap(box, dx, dy, others); dx = s.dx; dy = s.dy; drag.guides = s.guides; }
      start.forEach(function (s0) { s0.n.style.left = Math.round(s0.x + dx) + 'px'; s0.n.style.top = Math.round(s0.y + dy) + 'px'; });
      freeEnds.forEach(function (f) { f.g.setAttribute('data-' + f.k, Math.round(f.x + dx) + ',' + Math.round(f.y + dy)); });
      affected.forEach(route);
      renderOverlay();
    }, up: function () { if (moved) commit(); } };
  }

  // Smart guides: edges and centres line up with the other elements (like Figma)
  function snap(box, dx, dy, others) {
    var th = 6 / cam.z, bx = [box.x + dx, box.x + dx + box.w / 2, box.x + dx + box.w], by = [box.y + dy, box.y + dy + box.h / 2, box.y + dy + box.h];
    var bestX = null, bestY = null;
    others.forEach(function (r) {
      [r.x, r.x + r.w / 2, r.x + r.w].forEach(function (v) { bx.forEach(function (b) { var d = v - b; if (Math.abs(d) < th && (!bestX || Math.abs(d) < Math.abs(bestX.d))) bestX = { d: d, v: v }; }); });
      [r.y, r.y + r.h / 2, r.y + r.h].forEach(function (v) { by.forEach(function (b) { var d = v - b; if (Math.abs(d) < th && (!bestY || Math.abs(d) < Math.abs(bestY.d))) bestY = { d: d, v: v }; }); });
    });
    var guides = [];
    if (bestX) { dx += bestX.d; var gx = h('div', 'pm-guide'), sx = toScreen(bestX.v, 0).x; gx.style.left = sx + 'px'; gx.style.top = '0'; gx.style.width = '1px'; gx.style.height = '100%'; guides.push(gx); }
    if (bestY) { dy += bestY.d; var gy = h('div', 'pm-guide'), sy = toScreen(0, bestY.v).y; gy.style.top = sy + 'px'; gy.style.left = '0'; gy.style.height = '1px'; gy.style.width = '100%'; guides.push(gy); }
    return { dx: dx, dy: dy, guides: guides };
  }

  function startResize(el, k, e) {
    var r0 = rectOf(el), t = typeOf(el), sx = e.clientX, sy = e.clientY, ratio = r0.w / Math.max(r0.h, 1);
    var widthOnly = t === 'text' || t === 'page', lk = linksOf(el), tag = h('div', 'pm-size');
    if (t === 'text') el.removeAttribute('data-auto');
    drag = { kind: 'resize', sizeTag: tag, move: function (ev) {
      var dx = (ev.clientX - sx) / cam.z, dy = (ev.clientY - sy) / cam.z;
      var x = r0.x, y = r0.y, w = r0.w, hh = r0.h;
      if (k.indexOf('e') >= 0) w = r0.w + dx;
      if (k.indexOf('w') >= 0) { w = r0.w - dx; x = r0.x + dx; }
      if (!widthOnly) {
        if (k.indexOf('s') >= 0) hh = r0.h + dy;
        if (k.indexOf('n') >= 0) { hh = r0.h - dy; y = r0.y + dy; }
        var keep = (t === 'image') !== ev.shiftKey;      // pictures keep their shape (Shift frees them)
        if (keep && k.length === 2) { hh = w / ratio; if (k.indexOf('n') >= 0) y = r0.y + r0.h - hh; }
      }
      var minW = t === 'page' ? 240 : 24;
      if (w < minW) { if (k.indexOf('w') >= 0) x -= minW - w; w = minW; }
      if (hh < 16) { if (k.indexOf('n') >= 0) y -= 16 - hh; hh = 16; }
      place(el, x, y, w, widthOnly ? null : hh);
      lk.forEach(route);
      var b = toScreen(x + w / 2, y + (widthOnly ? rectOf(el).h : hh));
      tag.textContent = Math.round(w) + (widthOnly ? '' : ' × ' + Math.round(hh));
      tag.style.left = b.x + 'px'; tag.style.top = (b.y + 10) + 'px';
      renderOverlay();
    }, up: function () { commit(); } };
  }

  function startCreate(e, p) {
    var kind = tool, sx = e.clientX, sy = e.clientY, el = null, ghost = null;
    drag = { kind: 'create', move: function (ev) {
      if (Math.abs(ev.clientX - sx) + Math.abs(ev.clientY - sy) < 6) return;
      var q = toWorld(ev.clientX, ev.clientY), x = Math.min(p.x, q.x), y = Math.min(p.y, q.y), w = Math.abs(q.x - p.x), hh = Math.abs(q.y - p.y);
      if (ev.shiftKey) { w = hh = Math.max(w, hh); }
      if (!ghost) ghost = h('div', 'pm-marquee');
      var a = toScreen(x, y);
      ghost.style.left = a.x + 'px'; ghost.style.top = a.y + 'px'; ghost.style.width = w * cam.z + 'px'; ghost.style.height = hh * cam.z + 'px';
      ghost.style.borderRadius = kind === 'ellipse' ? '50%' : '';
      drag.marquee = ghost; drag.rect = { x: x, y: y, w: w, h: hh };
      renderOverlay();
    }, up: function () {
      doneWithTool();
      el = createAt(kind, p, this.rect || null);
    } };
  }
  function createAt(kind, p, r) {
    var el;
    if (kind === 'text') {
      el = make('text', p.x, p.y - 14, r && r.w > 40 ? { width: r.w } : {});
      if (r && r.w > 40) { el.style.left = r.x + 'px'; el.style.top = r.y + 'px'; }
    } else if (kind === 'sticky') {
      el = make('sticky', r ? r.x : p.x - 110, r ? r.y : p.y - 110);
      if (r && r.w > 40) place(el, r.x, r.y, Math.max(r.w, 80), Math.max(r.h, 80));
    } else if (kind === 'rect' || kind === 'ellipse' || kind === 'round') {
      var shape = kind === 'rect' ? 'rect' : kind;
      var w = r && r.w > 10 ? r.w : 200, hh = r && r.h > 10 ? r.h : (shape === 'ellipse' ? 140 : 120);
      el = make('shape', r ? r.x : p.x - w / 2, r ? r.y : p.y - hh / 2, { shape: shape, w: w, h: hh });
    } else if (kind === 'page') {
      el = make('page', p.x - 410, p.y - 60, { html: '<h1><br></h1><p><br></p>' });
    }
    if (!el) return null;
    setSel([el]);
    commit();
    if (hasText(el)) startEditing(el, null);
    return el;
  }

  function startDraw(e, p) {
    var kind = tool, pts = [p], path = svgEl('svg', { style: 'position:fixed;left:0;top:0;width:100%;height:100%;pointer-events:none;overflow:visible' });
    var line = svgEl('path', { fill: 'none', stroke: strong(penColor[kind]), 'stroke-width': (kind === 'marker' ? 18 : 3) * cam.z, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' });
    if (kind === 'marker') line.setAttribute('stroke-opacity', '0.42');
    path.appendChild(line); document.body.appendChild(path);
    function draw() { line.setAttribute('d', smooth(pts.map(function (q) { return toScreen(q.x, q.y); }))); }
    draw();
    drag = { kind: 'draw', move: function (ev) {
      var q = toWorld(ev.clientX, ev.clientY), l = pts[pts.length - 1];
      if (ev.shiftKey) { pts = [pts[0], q]; draw(); return; }       // Shift: a straight line (e.g. to underline)
      if (Math.abs(q.x - l.x) + Math.abs(q.y - l.y) > 1.5 / cam.z) { pts.push(q); draw(); }
    }, up: function () {
      document.body.removeChild(path);
      makeDrawing(pts, kind);
      commit();
    } };
  }

  function eraseAt(e) {
    var t = document.elementFromPoint(e.clientX, e.clientY), el = itemAt(t);
    if (el && typeOf(el) === 'draw') { els.removeChild(el); drag.removed++; }
  }

  // Connector from an element (id) or a point ("x,y"): released on an element it connects to it
  function startLink(from, e) {
    if (editing) stopEditing();
    var g = makeLink(from, from.indexOf(',') > 0 ? from : '0,0'), target = null;
    var p0 = toWorld(e.clientX, e.clientY);
    g.setAttribute('data-b', Math.round(p0.x) + ',' + Math.round(p0.y));
    route(g);
    if (hoverEl) { hoverEl.classList.remove('hover'); hoverEl = null; }
    drag = { kind: 'link', move: function (ev) {
      var q = toWorld(ev.clientX, ev.clientY), t = itemAt(document.elementFromPoint(ev.clientX, ev.clientY));
      if (t && (isLink(t) || t.id === from)) t = null;
      if (t !== target) { if (target) target.classList.remove('drop'); target = t; if (target) target.classList.add('drop'); }
      g.setAttribute('data-b', target ? target.id : Math.round(q.x) + ',' + Math.round(q.y));
      route(g);
    }, up: function (ev) {
      if (target) target.classList.remove('drop');
      var q = toWorld(ev.clientX, ev.clientY), a = endOf(g.getAttribute('data-a'));
      var far = a && (Math.abs(center(a).x - q.x) + Math.abs(center(a).y - q.y)) > 30;
      if (!target && !far) { links.removeChild(g); doneWithTool(); renderOverlay(); return; }
      setSel([g]);
      commit();
      doneWithTool();
      // released on empty board: offer to put something there, already connected
      if (!target && from.indexOf(',') < 0) quickAdd(g, ev.clientX, ev.clientY, q);
    } };
  }
  function quickAdd(g, sx, sy, q) {
    function add(kind, shape) {
      var el;
      if (kind === 'sticky') el = make('sticky', q.x, q.y - 110);
      else if (kind === 'text') el = make('text', q.x, q.y - 14);
      else el = make('shape', q.x, q.y - 60, { shape: shape, w: 200, h: shape === 'ellipse' ? 140 : 120 });
      var a = endOf(g.getAttribute('data-a')), r = rectOf(el);
      if (a && center(a).x > q.x) el.style.left = (q.x - r.w) + 'px';       // grows away from where the line comes from
      g.setAttribute('data-b', el.id);
      route(g); setSel([el]); commit();
      if (hasText(el)) startEditing(el, null);
    }
    openMenu([
      { head: 'Aggiungi qui, già collegato' },
      { label: 'Nota adesiva', icon: ICON.sticky, run: function () { add('sticky'); } },
      { label: 'Rettangolo', icon: ICON.rect, run: function () { add('shape', 'rect'); } },
      { label: 'Rettangolo arrotondato', icon: ICON.round, run: function () { add('shape', 'round'); } },
      { label: 'Ellisse', icon: ICON.ellipse, run: function () { add('shape', 'ellipse'); } },
      { label: 'Testo', icon: ICON.text, run: function () { add('text'); } }
    ], sx + 6, sy + 6);
  }
  function startEndDrag(g, k, e) {
    var target = null, other = g.getAttribute('data-' + (k === 'a' ? 'b' : 'a'));
    drag = { kind: 'end', move: function (ev) {
      var q = toWorld(ev.clientX, ev.clientY), t = itemAt(document.elementFromPoint(ev.clientX, ev.clientY));
      if (t && (isLink(t) || t.id === other)) t = null;
      if (t !== target) { if (target) target.classList.remove('drop'); target = t; if (target) target.classList.add('drop'); }
      g.setAttribute('data-' + k, target ? target.id : Math.round(q.x) + ',' + Math.round(q.y));
      route(g); renderOverlay();
    }, up: function () { if (target) target.classList.remove('drop'); commit(); } };
  }

  // ------------------------------------------------------------------ writing
  function startEditing(el, ev) {
    if (!el || !hasText(el) || locked(el)) return;
    if (editing && editing !== el) stopEditing();
    var c = el.querySelector('.pm-c');
    if (!c) { c = h('div', 'pm-c'); el.appendChild(c); }
    editing = el; el.classList.add('editing'); el.classList.remove('hover');
    el.__before = c.innerHTML;
    c.setAttribute('contenteditable', 'true');
    c.focus();
    var s = window.getSelection(), range = null;
    if (ev && document.caretRangeFromPoint) range = document.caretRangeFromPoint(ev.clientX, ev.clientY);
    if (!range || !c.contains(range.startContainer)) { range = document.createRange(); range.selectNodeContents(c); range.collapse(false); }
    s.removeAllRanges(); s.addRange(range);
    setSel([el]);
  }
  function stopEditing() {
    var el = editing; if (!el) return;
    editing = null;
    var c = el.querySelector('.pm-c');
    if (c) c.removeAttribute('contenteditable');
    el.classList.remove('editing');
    window.getSelection().removeAllRanges();
    if (typeOf(el) === 'text' && c && !c.textContent.replace(/ /g, ' ').trim() && !c.querySelector('img')) {
      linksOf(el).forEach(function (g) { g.parentNode.removeChild(g); });
      els.removeChild(el); setSel([]);
    }
    closePalette(true);
    commit();
    routeAll();
    renderOverlay();
  }
  B.stopEditing = function () { if (editing) stopEditing(); };
  B.isEditingText = function () { return !!editing; };

  function exec(cmd, val) { document.execCommand('styleWithCSS', false, cmd === 'hiliteColor' || cmd === 'foreColor'); document.execCommand(cmd, false, val); changed(); renderFmt(); }

  // ------------------------------------------------------------------ floating bars
  function placeBar(bar, r) {
    bar.style.left = '0px'; bar.style.top = '0px';
    var a = toScreen(r.x, r.y), b = toScreen(r.x + r.w, r.y + r.h);
    var w = bar.offsetWidth, hh = bar.offsetHeight, top = a.y - hh - 14;
    if (top < 8) top = b.y + 14;
    if (top + hh > innerHeight - 70) top = Math.max(8, a.y + 8);
    bar.style.left = clamp((a.x + b.x) / 2 - w / 2, 8, innerWidth - w - 8) + 'px';
    bar.style.top = top + 'px';
  }
  function segButtons(parent, options, current, apply) {
    var seg = h('div', 'pm-seg');
    options.forEach(function (o) {
      var b = button(o[1], o[2], o[3] || '', function () { apply(o[0]); }, 'small');
      if (o[0] === current) b.classList.add('on');
      seg.appendChild(b);
    });
    parent.appendChild(seg);
  }
  function renderProps() {
    props.innerHTML = '';
    if (!sel.length || editing || drag) { props.classList.remove('show'); return; }
    var types = {}; sel.forEach(function (n) { types[isLink(n) ? 'link' : typeOf(n)] = true; });
    var first = sel[0];
    // color
    if (!types.image && !types.page) {
      var cur = first.getAttribute('data-color'), sw = h('span', 'pm-swatch');
      var colorKind = types.sticky ? 'soft' : 'strong';
      sw.style.background = colorKind === 'soft' ? (SOFT[cur || 'yellow']) : (strong(cur) || (types.shape ? '#ffffff' : '#1d2127'));
      props.appendChild(button(sw.outerHTML, 'Colore', '', function (ev, b) { openColorPalette(b, colorKind, cur, setColor); }, 'small'));
    }
    if (types.text || types.sticky || types.shape) {
      segButtons(props, [['s', 'S', 'Testo piccolo'], ['m', 'M', 'Testo normale'], ['l', 'L', 'Testo grande'], ['xl', 'XL', 'Testo molto grande']],
        first.getAttribute('data-size') || 'm', setSize);
    }
    if (types.shape && Object.keys(types).length === 1) {
      segButtons(props, [['rect', ICON.rect, 'Rettangolo'], ['round', ICON.round, 'Arrotondato'], ['ellipse', ICON.ellipse, 'Ellisse']],
        first.getAttribute('data-shape'), function (s) { sel.forEach(function (n) { n.setAttribute('data-shape', s); }); commit(); renderOverlay(); });
    }
    if (types.link && Object.keys(types).length === 1) {
      segButtons(props, [['curve', ICON.curve, 'Curva'], ['straight', ICON.straight, 'Dritta'], ['elbow', ICON.elbow, 'Ad angolo']],
        first.getAttribute('data-route'), function (v) { linkSet('data-route', v); });
      segButtons(props, [['none', ICON.headNone, 'Senza frecce'], ['end', ICON.headEnd, 'Freccia alla fine'], ['both', ICON.headBoth, 'Frecce ai due lati']],
        first.getAttribute('data-head'), function (v) { linkSet('data-head', v); });
      segButtons(props, [['1', '<span style="display:inline-block;width:16px;height:1px;background:currentColor"></span>', 'Sottile'],
        ['2', '<span style="display:inline-block;width:16px;height:2px;background:currentColor"></span>', 'Media'],
        ['4', '<span style="display:inline-block;width:16px;height:4px;background:currentColor"></span>', 'Spessa']],
        first.getAttribute('data-w') || '2', function (v) { linkSet('data-w', v); });
      var dashB = button(ICON.dash, 'Tratteggiata', '', function () { linkSet('data-dash', first.hasAttribute('data-dash') ? null : ''); }, 'small');
      if (first.hasAttribute('data-dash')) dashB.classList.add('on');
      props.appendChild(dashB);
      props.appendChild(button(ICON.label, 'Etichetta', 'Doppio clic', function () { editLabel(first); }, 'small'));
    }
    if (sel.length === 1 && hasText(first) && !locked(first))
      props.appendChild(button(ICON.edit, 'Scrivi', 'Invio', function () { startEditing(first, null); }, 'small'));
    props.appendChild(h('div', 'pm-sep'));
    var anyLocked = sel.some(locked);
    var lockB = button(anyLocked ? ICON.lock : ICON.unlock, anyLocked ? 'Sblocca' : 'Blocca (non si sposta più)', 'Ctrl+Maiusc+L', toggleLock, 'small');
    if (anyLocked) lockB.classList.add('on');
    props.appendChild(lockB);
    props.appendChild(button(ICON.trash, 'Elimina', 'Canc', deleteSel, 'small'));
    props.appendChild(button(ICON.more, 'Altro', 'tasto destro', function (ev, b) { var r = b.getBoundingClientRect(); openMenu(itemMenu(), r.left, r.bottom + 6); }, 'small'));
    props.classList.add('show');
    var r = contentRect(sel);
    if (r) placeBar(props, r);
  }
  function linkSet(attr, v) {
    sel.filter(isLink).forEach(function (g) { if (v == null) g.removeAttribute(attr); else g.setAttribute(attr, v); route(g); });
    commit(); renderOverlay();
  }
  function setColor(name) {
    sel.forEach(function (n) {
      if (isLink(n)) { n.setAttribute('data-color', name); route(n); return; }
      var t = typeOf(n);
      if (t === 'draw') {
        n.setAttribute('data-color', name);
        each(n.querySelectorAll('.pm-dp'), function (p) { p.setAttribute('stroke', strong(name)); });
      } else if (t !== 'image' && t !== 'page') n.setAttribute('data-color', name);
    });
    commit(); renderOverlay();
  }
  function setSize(s) { sel.forEach(function (n) { if (!isLink(n) && hasText(n)) { if (s === 'm') n.removeAttribute('data-size'); else n.setAttribute('data-size', s); } }); commit(); routeAll(); renderOverlay(); }

  function renderFmt() {
    if (!editing || drag) { fmt.classList.remove('show'); return; }
    if (!fmt.__built) buildFmt();
    each(fmt.querySelectorAll('[data-cmd]'), function (b) {
      var on = false; try { on = document.queryCommandState(b.getAttribute('data-cmd')); } catch (e) { }
      b.classList.toggle('on', on);
    });
    fmt.classList.add('show');
    placeBar(fmt, rectOf(editing));
  }
  function buildFmt() {
    fmt.__built = true;
    function cmdB(icon, title, key, cmd, val) { var b = button(icon, title, key, function () { exec(cmd, val); }, 'small'); if (val == null) b.setAttribute('data-cmd', cmd); fmt.appendChild(b); }
    var blocks = h('div', 'pm-seg');
    [['H1', 'Titolo', '<h1>'], ['H2', 'Sottotitolo', '<h2>'], ['¶', 'Testo normale', '<p>']].forEach(function (o) {
      blocks.appendChild(button(o[0], o[1], '', function () { exec('formatBlock', o[2]); }, 'small'));
    });
    fmt.appendChild(blocks);
    fmt.appendChild(h('div', 'pm-sep'));
    cmdB('<b>B</b>', 'Grassetto', 'Ctrl+B', 'bold');
    cmdB('<i>I</i>', 'Corsivo', 'Ctrl+I', 'italic');
    cmdB('<u>U</u>', 'Sottolineato', 'Ctrl+U', 'underline');
    cmdB('<s>S</s>', 'Barrato', 'Ctrl+Maiusc+X', 'strikeThrough');
    fmt.appendChild(button(ICON.tcolor, 'Colore del testo', '', function (ev, b) { openColorPalette(b, 'strong', null, function (c) { restoreSel(); exec('foreColor', strong(c)); }, true); }, 'small'));
    fmt.appendChild(button(ICON.hl, 'Evidenzia', '', function (ev, b) { openHighlightPalette(b); }, 'small'));
    fmt.appendChild(h('div', 'pm-sep'));
    cmdB(ICON.list, 'Elenco puntato', '', 'insertUnorderedList');
    cmdB(ICON.olist, 'Elenco numerato', '', 'insertOrderedList');
    cmdB(ICON.aleft, 'Allinea a sinistra', '', 'justifyLeft');
    cmdB(ICON.acenter, 'Al centro', '', 'justifyCenter');
    cmdB(ICON.aright, 'Allinea a destra', '', 'justifyRight');
    fmt.appendChild(h('div', 'pm-sep'));
    fmt.appendChild(button(ICON.href, 'Link', 'Ctrl+K', function () { askLink(); }, 'small'));
  }
  // The selection inside the text, kept while a palette or a field has the focus
  var savedRange = null;
  function keepSel() { var s = window.getSelection(); if (s.rangeCount && editing && editing.contains(s.anchorNode)) savedRange = s.getRangeAt(0).cloneRange(); }
  function restoreSel() {
    if (!savedRange || !editing) return;
    var c = editing.querySelector('.pm-c'); c.focus();
    var s = window.getSelection(); s.removeAllRanges(); s.addRange(savedRange);
  }
  function askLink() {
    keepSel();
    var r = rectOf(editing), a = toScreen(r.x, r.y + r.h);
    labelBox.innerHTML = '';
    var input = h('input', 'pm-input'); input.placeholder = 'Indirizzo del link (https://...)';
    labelBox.appendChild(input);
    labelBox.style.padding = '6px';
    labelBox.classList.add('show');
    labelBox.style.left = clamp(a.x, 8, innerWidth - 260) + 'px'; labelBox.style.top = (a.y + 10) + 'px';
    input.focus();
    labelBox.__done = function (ok) {
      var v = input.value.trim();
      labelBox.classList.remove('show');
      restoreSel();
      if (ok && v) { if (!/^[a-z]+:/i.test(v)) v = 'https://' + v; exec('createLink', v); }
    };
    input.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); labelBox.__done(true); } if (e.key === 'Escape') { e.preventDefault(); labelBox.__done(false); } e.stopPropagation(); });
  }
  function editLabel(g) {
    var mid = g.__mid || { x: 0, y: 0 }, a = toScreen(mid.x, mid.y);
    labelBox.innerHTML = '';
    var input = h('input', 'pm-input'); input.value = g.getAttribute('data-label') || ''; input.placeholder = 'Etichetta del collegamento';
    input.style.width = '200px';
    labelBox.appendChild(input); labelBox.style.padding = '6px';
    labelBox.classList.add('show');
    labelBox.style.left = clamp(a.x - 106, 8, innerWidth - 230) + 'px'; labelBox.style.top = (a.y - 20) + 'px';
    input.focus(); input.select();
    labelBox.__done = function (ok) {
      labelBox.classList.remove('show');
      if (!ok) return;
      var v = input.value.trim();
      if (v) g.setAttribute('data-label', v); else g.removeAttribute('data-label');
      route(g); commit(); renderOverlay();
    };
    input.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); labelBox.__done(true); } if (e.key === 'Escape') { e.preventDefault(); labelBox.__done(false); } e.stopPropagation(); });
  }
  function finishLabel(ok) { if (labelBox.__done) labelBox.__done(ok); labelBox.__done = null; labelBox.classList.remove('show'); }

  // ------------------------------------------------------------------ palettes
  function openColorPalette(anchorEl, kind, cur, apply, keepText) {
    if (keepText) keepSel();
    palette.innerHTML = '';
    COLORS.forEach(function (c) {
      var s = h('span', 'pm-swatch' + (c[0] === cur ? ' cur' : ''));
      s.style.background = kind === 'soft' ? SOFT[c[0]] : c[1];
      s.addEventListener('mousedown', function (e) { e.preventDefault(); e.stopPropagation(); });
      s.addEventListener('click', function (e) { e.stopPropagation(); closePalette(true); apply(c[0]); });
      tipFor(s, c[2], '');
      palette.appendChild(s);
    });
    showPalette(anchorEl);
  }
  function openHighlightPalette(anchorEl) {
    keepSel();
    palette.innerHTML = '';
    HIGHLIGHTS.forEach(function (c) {
      var s = h('span', 'pm-swatch');
      s.style.background = c === 'transparent' ? 'linear-gradient(135deg,#fff 45%,#e03131 45%,#e03131 55%,#fff 55%)' : c;
      s.addEventListener('mousedown', function (e) { e.preventDefault(); e.stopPropagation(); });
      s.addEventListener('click', function (e) { e.stopPropagation(); closePalette(true); restoreSel(); exec('hiliteColor', c); });
      tipFor(s, c === 'transparent' ? 'Togli evidenziazione' : 'Evidenzia', '');
      palette.appendChild(s);
    });
    showPalette(anchorEl);
  }
  function openPenPalette(kind) {
    palette.innerHTML = '';
    COLORS.forEach(function (c) {
      var s = h('span', 'pm-swatch' + (penColor[kind] === c[0] ? ' cur' : ''));
      s.style.background = c[1];
      s.addEventListener('mousedown', function (e) { e.preventDefault(); e.stopPropagation(); });
      s.addEventListener('click', function (e) { e.stopPropagation(); penColor[kind] = c[0]; openPenPalette(kind); });
      tipFor(s, c[2], '');
      palette.appendChild(s);
    });
    palette.classList.add('show');
    palette.__pen = true;
    var r = dock.getBoundingClientRect();
    palette.style.left = (r.left + r.width / 2 - palette.offsetWidth / 2) + 'px';
    palette.style.top = (r.top - palette.offsetHeight - 10) + 'px';
  }
  function showPalette(anchorEl) {
    palette.__pen = false;
    palette.classList.add('show');
    var r = anchorEl.getBoundingClientRect(), top = r.bottom + 8;
    if (top + palette.offsetHeight > innerHeight - 8) top = r.top - palette.offsetHeight - 8;
    palette.style.left = clamp(r.left, 8, innerWidth - palette.offsetWidth - 8) + 'px';
    palette.style.top = top + 'px';
  }
  function closePalette(evenPen) { if (!palette) return; if (palette.__pen && !evenPen) return; if (palette.__pen && (tool === 'pen' || tool === 'marker')) return; palette.classList.remove('show'); }

  // ------------------------------------------------------------------ actions
  function deleteSel() {
    if (!sel.length) return;
    sel.forEach(function (n) {
      if (!n.parentNode) return;
      if (!isLink(n)) linksOf(n).forEach(function (g) { g.parentNode && g.parentNode.removeChild(g); });
      n.parentNode.removeChild(n);
    });
    setSel([]); commit();
  }
  function toggleLock() {
    var anyLocked = sel.some(locked);
    sel.forEach(function (n) { if (isLink(n)) return; if (anyLocked) n.removeAttribute('data-lock'); else n.setAttribute('data-lock', ''); });
    commit(); renderOverlay();
    showToast(anyLocked ? 'Sbloccato' : 'Bloccato: non si sposta finché non lo sblocchi');
  }
  function order(where) {
    var list = sel.filter(function (n) { return !isLink(n); });
    if (!list.length) return;
    list.sort(function (a, b) { return Array.prototype.indexOf.call(els.children, a) - Array.prototype.indexOf.call(els.children, b); });
    if (where === 'front') list.forEach(function (n) { els.appendChild(n); });
    else if (where === 'back') list.slice().reverse().forEach(function (n) { els.insertBefore(n, els.firstChild); });
    else if (where === 'up') list.slice().reverse().forEach(function (n) { var nx = n.nextElementSibling; if (nx) els.insertBefore(nx, n); });
    else list.forEach(function (n) { var pv = n.previousElementSibling; if (pv) els.insertBefore(n, pv); });
    commit(); renderOverlay();
  }
  function alignSel(how) {
    var list = sel.filter(function (n) { return !isLink(n) && !locked(n); });
    if (list.length < 2) return;
    var all = contentRect(list);
    if (how === 'dh' || how === 'dv') {
      var horiz = how === 'dh';
      list.sort(function (a, b) { return horiz ? rectOf(a).x - rectOf(b).x : rectOf(a).y - rectOf(b).y; });
      var total = list.reduce(function (s, n) { return s + (horiz ? rectOf(n).w : rectOf(n).h); }, 0);
      var gap = ((horiz ? all.w : all.h) - total) / (list.length - 1), pos = horiz ? all.x : all.y;
      list.forEach(function (n) { var r = rectOf(n); if (horiz) n.style.left = Math.round(pos) + 'px'; else n.style.top = Math.round(pos) + 'px'; pos += (horiz ? r.w : r.h) + gap; });
    } else list.forEach(function (n) {
      var r = rectOf(n);
      if (how === 'l') n.style.left = all.x + 'px';
      if (how === 'c') n.style.left = Math.round(all.x + all.w / 2 - r.w / 2) + 'px';
      if (how === 'r') n.style.left = Math.round(all.x + all.w - r.w) + 'px';
      if (how === 't') n.style.top = all.y + 'px';
      if (how === 'm') n.style.top = Math.round(all.y + all.h / 2 - r.h / 2) + 'px';
      if (how === 'b') n.style.top = Math.round(all.y + all.h - r.h) + 'px';
    });
    routeAll(); commit(); renderOverlay();
  }

  // Copies: elements, connectors between them, positions kept (pasted where the mouse is)
  function payload(list) {
    list = list || sel;
    var elsOut = list.filter(function (n) { return !isLink(n); }), ids = elsOut.map(function (n) { return n.id; });
    var linksOut = allLinks().filter(function (g) { return ids.indexOf(g.getAttribute('data-a')) >= 0 && ids.indexOf(g.getAttribute('data-b')) >= 0; });
    list.filter(isLink).forEach(function (g) { if (linksOut.indexOf(g) < 0) {
      var a = g.getAttribute('data-a'), b = g.getAttribute('data-b');
      if ((a.indexOf(',') > 0 || ids.indexOf(a) >= 0) && (b.indexOf(',') > 0 || ids.indexOf(b) >= 0)) linksOut.push(g);
    } });
    return JSON.stringify({ pm: 'board', els: elsOut.map(function (n) { return clean(n.cloneNode(true)).outerHTML; }),
      links: linksOut.map(function (g) { var c = g.cloneNode(true); c.classList.remove('sel'); return c.outerHTML; }) });
  }
  function pasteItems(data, at) {
    var o; try { o = JSON.parse(data); } catch (e) { return false; }
    if (!o || o.pm !== 'board') return false;
    var tmp = h('div'), map = {}, added = [];
    o.els.forEach(function (html) {
      tmp.innerHTML = html;
      var n = tmp.firstElementChild; if (!n) return;
      var old = n.id; n.id = uid(); map[old] = n.id;
      els.appendChild(n); added.push(n);
    });
    o.links.forEach(function (html) {
      tmp.innerHTML = '<svg>' + html + '</svg>';
      var g = tmp.firstElementChild && tmp.firstElementChild.firstElementChild; if (!g) return;
      g.id = uid();
      ['a', 'b'].forEach(function (k) { var v = g.getAttribute('data-' + k); if (map[v]) g.setAttribute('data-' + k, map[v]); });
      links.appendChild(g); added.push(g);
    });
    var r = contentRect(added.filter(function (n) { return !isLink(n); }));
    if (r && at) {
      var dx = at.x - (r.x + r.w / 2), dy = at.y - (r.y + r.h / 2);
      added.forEach(function (n) {
        if (isLink(n)) { ['a', 'b'].forEach(function (k) { var v = n.getAttribute('data-' + k); if (v.indexOf(',') > 0) { var q = v.split(','); n.setAttribute('data-' + k, Math.round(+q[0] + dx) + ',' + Math.round(+q[1] + dy)); } }); return; }
        n.style.left = Math.round((parseFloat(n.style.left) || 0) + dx) + 'px'; n.style.top = Math.round((parseFloat(n.style.top) || 0) + dy) + 'px';
      });
    }
    added.filter(isLink).forEach(route);
    setSel(added); commit();
    return true;
  }
  function duplicateSel(offset) {
    if (!sel.length) return;
    var data = payload(), r = contentRect(sel);
    var at = r ? { x: r.x + r.w / 2 + offset, y: r.y + r.h / 2 + offset } : null;
    pasteItems(data, at);
  }
  function pastePoint() {
    if (pendingPoint) { var p = pendingPoint; pendingPoint = null; return p; }
    if (mouse.inside) return toWorld(mouse.x, mouse.y);
    return toWorld(innerWidth / 2, innerHeight / 2);
  }

  B.copyPayload = function () { return sel.length ? payload() : ''; };
  B.copyText = function () {
    return sel.filter(function (n) { return !isLink(n); }).map(function (n) { return (n.innerText || '').trim(); }).filter(Boolean).join('\n\n');
  };
  B.cut = function () { deleteSel(); };
  B.hasSelection = function () { return sel.length > 0; };
  B.pasteBoard = function (data) { return pasteItems(data, pastePoint()); };
  B.pasteText = function (text, html) {
    var p = pastePoint(), content = html || esc(text).replace(/\n/g, '<br>');
    var long = (text || '').length > 280 || /<(p|h\d|ul|ol|table|img)[\s>]/i.test(html || '');
    var el = long ? make('page', p.x - 410, p.y - 40, { html: content }) : make('text', p.x, p.y - 14, { html: content, width: (text || '').length > 40 ? 360 : null });
    if (!long && (text || '').length <= 40) el.setAttribute('data-auto', '');
    setSel([el]); commit();
  };
  B.addImages = function (json) {
    var list; try { list = JSON.parse(json); } catch (e) { return; }
    var p = pastePoint(), x = p.x, y = p.y, made = [], left = list.length;
    list.forEach(function (src, i) {
      makeImage(src, x + i * 28, y + i * 28, function (el) {
        if (el) { var r = rectOf(el); el.style.left = Math.round(x + i * 28 - (i === 0 ? r.w / 2 : r.w / 2)) + 'px'; el.style.top = Math.round(y + i * 28 - r.h / 2) + 'px'; made.push(el); }
        if (--left === 0) { setSel(made); commit(); }
      });
    });
  };
  B.addPage = function (html) {
    var p = pastePoint(), el = make('page', p.x - 410, p.y - 60, { html: html });
    setSel([el]); commit(); routeAll();
  };
  B.setPendingPoint = function () { pendingPoint = toWorld(mouse.x, mouse.y); };
  B.setPendingPointAt = function (sx, sy) { pendingPoint = toWorld(sx, sy); };

  // ------------------------------------------------------------------ menus
  function openMenu(items, x, y, above) {
    menu.innerHTML = '';
    fillMenu(menu, items);
    menu.classList.add('show');
    var w = menu.offsetWidth, hh = menu.offsetHeight;
    if (above) y = y - hh - 8;
    menu.style.left = clamp(x, 6, innerWidth - w - 6) + 'px';
    menu.style.top = clamp(y, 6, innerHeight - hh - 6) + 'px';
  }
  function fillMenu(box, items) {
    items.forEach(function (it) {
      if (!it || it.hidden) return;
      if (it.sep) { box.appendChild(h('div', 'pm-msep')); return; }
      if (it.head) { box.appendChild(h('div', 'pm-mhead', esc(it.head))); return; }
      if (it.swatches) {
        var row = h('div', 'pm-mswatches');
        COLORS.forEach(function (c) {
          var s = h('span', 'pm-swatch' + (c[0] === it.current ? ' cur' : ''));
          s.style.background = it.soft ? SOFT[c[0]] : c[1];
          s.addEventListener('click', function (e) { e.stopPropagation(); closeMenu(); it.swatches(c[0]); });
          tipFor(s, c[2], '');
          row.appendChild(s);
        });
        box.appendChild(row); return;
      }
      var mi = h('div', 'pm-mi' + (it.disabled ? ' dis' : ''));
      mi.addEventListener('mousedown', function (e) { e.preventDefault(); e.stopPropagation(); });
      mi.innerHTML = '<span class="ic">' + (it.icon || (it.check ? '✓' : '')) + '</span><span class="lb">' + esc(it.label) + '</span>'
        + (it.key ? '<span class="k">' + esc(it.key) + '</span>' : '') + (it.sub ? '<span class="arr">›</span>' : '');
      if (it.sub) {
        var subBox = h('div', 'pm-panel pm-menu');
        fillMenu(subBox, it.sub);
        mi.addEventListener('mouseenter', function () {
          each(box.querySelectorAll(':scope > .pm-mi.open'), function (o) { o.classList.remove('open'); });
          each(document.querySelectorAll('.pm-menu.sub'), function (o) { if (!o.contains(mi)) o.parentNode && o.parentNode.removeChild(o); });
          mi.classList.add('open');
          subBox.className = 'pm-panel pm-menu sub show';
          document.body.appendChild(subBox);
          var r = mi.getBoundingClientRect(), w = subBox.offsetWidth, hh = subBox.offsetHeight;
          var x = r.right + 4; if (x + w > innerWidth - 6) x = r.left - w - 4;
          subBox.style.left = x + 'px'; subBox.style.top = clamp(r.top - 6, 6, innerHeight - hh - 6) + 'px';
        });
      } else {
        mi.addEventListener('mouseenter', function () {
          each(box.querySelectorAll('.pm-mi.open'), function (o) { o.classList.remove('open'); });
          if (box === menu) each(document.querySelectorAll('.pm-menu.sub'), function (o) { o.parentNode.removeChild(o); });
        });
        mi.addEventListener('click', function (e) { e.stopPropagation(); closeMenu(); if (it.run) it.run(); });
      }
      box.appendChild(mi);
    });
  }
  function closeMenu() {
    if (!menu) return;
    menu.classList.remove('show');
    each(document.querySelectorAll('.pm-menu.sub'), function (o) { o.parentNode.removeChild(o); });
  }

  function boardMenu() {
    function at(kind) { return function () { createAt(kind, menuPoint, null); }; }
    return [
      { label: 'Incolla', key: 'Ctrl+V', icon: ICON.paste, run: function () { pendingPoint = menuPoint; send('paste'); } },
      { sep: true },
      { head: 'Aggiungi' },
      { label: 'Testo', key: 'T', icon: ICON.text, run: at('text') },
      { label: 'Nota adesiva', key: 'S', icon: ICON.sticky, run: at('sticky') },
      { label: 'Forma', icon: ICON.rect, sub: [
        { label: 'Rettangolo', key: 'R', icon: ICON.rect, run: at('rect') },
        { label: 'Rettangolo arrotondato', icon: ICON.round, run: at('round') },
        { label: 'Ellisse', key: 'O', icon: ICON.ellipse, run: at('ellipse') }] },
      { label: 'Pagina di testo', icon: ICON.page, run: at('page') },
      { label: 'Immagine...', key: 'I', icon: ICON.image, run: function () { pendingPoint = menuPoint; send('image'); } },
      { label: 'Importa un documento...', key: 'Ctrl+O', icon: ICON.page, run: function () { pendingPoint = menuPoint; send('import'); } },
      { sep: true },
      { label: 'Strumento', icon: ICON.pen, sub: [
        { label: 'Seleziona', key: 'V', icon: ICON.select, run: function () { setTool('select'); } },
        { label: 'Mano', key: 'H', icon: ICON.hand, run: function () { setTool('hand'); } },
        { label: 'Connettore', key: 'C', icon: ICON.link, run: function () { setTool('link'); } },
        { label: 'Penna', key: 'P', icon: ICON.pen, run: function () { setTool('pen'); } },
        { label: 'Evidenziatore', key: 'M', icon: ICON.marker, run: function () { setTool('marker'); } },
        { label: 'Gomma', key: 'E', icon: ICON.eraser, run: function () { setTool('eraser'); } }] },
      { label: 'Seleziona tutto', key: 'Ctrl+A', icon: ICON.select, run: selectAll, disabled: !allItems().length },
      { sep: true },
      { label: 'Adatta alla vista', key: 'Maiusc+1', icon: ICON.fit, run: fitAll },
      { label: 'Zoom 100%', key: 'Ctrl+0', icon: ICON.zoom, run: function () { zoomSmooth(1, menuScreen.x, menuScreen.y); } },
      { label: 'Griglia di punti', icon: ICON.grid, check: grid, run: function () { grid = !grid; viewport.classList.toggle('grid', grid); send('grid', grid); } },
      { sep: true },
      { label: 'Annulla', key: 'Ctrl+Z', icon: ICON.undo, run: B.undo, disabled: hpos <= 0 }
    ];
  }
  function itemMenu() {
    var only = sel.length === 1 ? sel[0] : null, types = {};
    sel.forEach(function (n) { types[isLink(n) ? 'link' : typeOf(n)] = true; });
    var elsSel = sel.filter(function (n) { return !isLink(n); }), anyLocked = sel.some(locked);
    var colorable = !types.image && !types.page;
    return [
      { label: 'Scrivi', key: 'Invio', icon: ICON.edit, hidden: !(only && !isLink(only) && hasText(only) && !locked(only)), run: function () { startEditing(only, null); } },
      { label: 'Etichetta...', key: 'Doppio clic', icon: ICON.label, hidden: !(only && isLink(only)), run: function () { editLabel(only); } },
      { label: 'Collega a...', key: 'trascina un punto blu', icon: ICON.link, hidden: !(only && !isLink(only)), run: function () { linkFromMenu(only); } },
      { sep: true, hidden: !only },
      { label: 'Taglia', key: 'Ctrl+X', icon: ICON.cut, run: function () { send('cut'); } },
      { label: 'Copia', key: 'Ctrl+C', icon: ICON.copy, run: function () { send('copy'); } },
      { label: 'Incolla', key: 'Ctrl+V', icon: ICON.paste, run: function () { pendingPoint = menuPoint; send('paste'); } },
      { label: 'Duplica', key: 'Ctrl+D', icon: ICON.dup, run: function () { duplicateSel(30); } },
      { label: 'Elimina', key: 'Canc', icon: ICON.trash, run: deleteSel },
      { sep: true },
      { label: 'Colore', icon: '<span class="pm-swatch" style="width:14px;height:14px;background:' + (types.sticky ? SOFT[(sel[0].getAttribute('data-color') || 'yellow')] : (strong(sel[0].getAttribute('data-color')) || '#868e96')) + '"></span>',
        hidden: !colorable, sub: [{ swatches: setColor, soft: !!types.sticky, current: sel[0].getAttribute('data-color') }] },
      { label: 'Dimensione del testo', icon: ICON.text, hidden: !(types.text || types.sticky || types.shape), sub: [
        { label: 'Piccolo', run: function () { setSize('s'); } }, { label: 'Normale', run: function () { setSize('m'); } },
        { label: 'Grande', run: function () { setSize('l'); } }, { label: 'Molto grande', run: function () { setSize('xl'); } }] },
      { label: 'Forma', icon: ICON.rect, hidden: !(types.shape && Object.keys(types).length === 1), sub: [
        { label: 'Rettangolo', icon: ICON.rect, run: function () { elsSel.forEach(function (n) { n.setAttribute('data-shape', 'rect'); }); commit(); renderOverlay(); } },
        { label: 'Arrotondato', icon: ICON.round, run: function () { elsSel.forEach(function (n) { n.setAttribute('data-shape', 'round'); }); commit(); renderOverlay(); } },
        { label: 'Ellisse', icon: ICON.ellipse, run: function () { elsSel.forEach(function (n) { n.setAttribute('data-shape', 'ellipse'); }); commit(); renderOverlay(); } }] },
      { label: 'Linea', icon: ICON.curve, hidden: !(types.link && Object.keys(types).length === 1), sub: [
        { label: 'Curva', icon: ICON.curve, run: function () { linkSet('data-route', 'curve'); } },
        { label: 'Dritta', icon: ICON.straight, run: function () { linkSet('data-route', 'straight'); } },
        { label: 'Ad angolo', icon: ICON.elbow, run: function () { linkSet('data-route', 'elbow'); } },
        { sep: true },
        { label: 'Senza frecce', icon: ICON.headNone, run: function () { linkSet('data-head', 'none'); } },
        { label: 'Freccia alla fine', icon: ICON.headEnd, run: function () { linkSet('data-head', 'end'); } },
        { label: 'Frecce ai due lati', icon: ICON.headBoth, run: function () { linkSet('data-head', 'both'); } },
        { sep: true },
        { label: 'Tratteggiata', icon: ICON.dash, check: sel[0].hasAttribute('data-dash'), run: function () { linkSet('data-dash', sel[0].hasAttribute('data-dash') ? null : ''); } }] },
      { label: 'Ordine', icon: ICON.front, hidden: !elsSel.length, sub: [
        { label: 'Porta in primo piano', key: 'Ctrl+Maiusc+]', run: function () { order('front'); } },
        { label: 'Porta avanti', key: 'Ctrl+]', run: function () { order('up'); } },
        { label: 'Porta indietro', key: 'Ctrl+[', run: function () { order('down'); } },
        { label: 'Porta in fondo', key: 'Ctrl+Maiusc+[', run: function () { order('back'); } }] },
      { label: 'Allinea', icon: ICON.align, hidden: elsSel.length < 2, sub: [
        { label: 'A sinistra', run: function () { alignSel('l'); } }, { label: 'Al centro', run: function () { alignSel('c'); } },
        { label: 'A destra', run: function () { alignSel('r'); } }, { sep: true },
        { label: 'In alto', run: function () { alignSel('t'); } }, { label: 'Al centro (verticale)', run: function () { alignSel('m'); } },
        { label: 'In basso', run: function () { alignSel('b'); } }, { sep: true },
        { label: 'Distribuisci in orizzontale', disabled: elsSel.length < 3, run: function () { alignSel('dh'); } },
        { label: 'Distribuisci in verticale', disabled: elsSel.length < 3, run: function () { alignSel('dv'); } }] },
      { label: anyLocked ? 'Sblocca' : 'Blocca', key: 'Ctrl+Maiusc+L', icon: anyLocked ? ICON.unlock : ICON.lock, hidden: !elsSel.length, run: toggleLock },
      { sep: true },
      { label: 'Zoom sulla selezione', key: 'Maiusc+2', icon: ICON.zoom, run: fitSelection },
      { label: 'Copia come testo', icon: ICON.text, hidden: !elsSel.length, run: function () { send('copytext'); } }
    ];
  }
  // While writing: the usual text commands
  function textMenu() {
    function c(cmd) { return function () { try { document.execCommand(cmd, false, null); } catch (e) { } changed(); }; }
    return [
      { label: 'Taglia', key: 'Ctrl+X', icon: ICON.cut, run: c('cut') },
      { label: 'Copia', key: 'Ctrl+C', icon: ICON.copy, run: c('copy') },
      { label: 'Incolla', key: 'Ctrl+V', icon: ICON.paste, run: function () { send('pastetext'); } },
      { label: 'Incolla senza formattazione', key: 'Ctrl+Maiusc+V', run: function () { send('pasteplain'); } },
      { sep: true },
      { label: 'Grassetto', key: 'Ctrl+B', run: function () { exec('bold'); } },
      { label: 'Corsivo', key: 'Ctrl+I', run: function () { exec('italic'); } },
      { label: 'Sottolineato', key: 'Ctrl+U', run: function () { exec('underline'); } },
      { label: 'Evidenzia in giallo', icon: ICON.hl, run: function () { exec('hiliteColor', '#fff3a3'); } },
      { label: 'Link...', key: 'Ctrl+K', icon: ICON.href, run: askLink },
      { sep: true },
      { label: 'Seleziona tutto il testo', key: 'Ctrl+A', run: function () { var cc = editing.querySelector('.pm-c'), r = document.createRange(); r.selectNodeContents(cc); var s = window.getSelection(); s.removeAllRanges(); s.addRange(r); } },
      { label: 'Fine scrittura', key: 'Esc', run: function () { var el = editing; stopEditing(); if (el.parentNode) setSel([el]); } }
    ];
  }
  B.insertText = function (text) { if (editing) { document.execCommand('insertText', false, text); changed(); } };
  B.insertHtml = function (html) { if (editing) { document.execCommand('insertHTML', false, html); changed(); } };
  // ------------------------------------------------------------------ find (Ctrl+F)
  // Every match gets a yellow box, the current one orange, and the view glides to it. The boxes live in their
  // own layer of the world (never in the elements), so the document itself is never touched by a search.
  var findLayer = null, findState = null;
  function findBoxes() {
    if (!findLayer) { findLayer = h('div'); findLayer.id = 'pm-find'; findLayer.style.cssText = 'position:absolute;left:0;top:0;width:0;height:0;pointer-events:none'; }
    if (findLayer.parentNode !== world) world.appendChild(findLayer);
    findLayer.innerHTML = '';
    return findLayer;
  }
  B.find = function (q, cs, dir) {
    var blocks = /^(P|DIV|LI|H[1-6]|TD|TH|BLOCKQUOTE|PRE|TR|TABLE|UL|OL|SECTION|ARTICLE|DT|DD|FIGCAPTION|CAPTION)$/;
    function blockOf(n) { var e = n.parentNode; while (e && e !== els && !(e.nodeType === 1 && blocks.test(e.nodeName))) e = e.parentNode; return e; }
    function elOf(n) { var e = n; while (e && e.parentNode !== els) e = e.parentNode; return e; }
    var walker = document.createTreeWalker(els, NodeFilter.SHOW_TEXT, null, false);
    var text = '', nodes = [], starts = [], lastBlock = null, n;
    while ((n = walker.nextNode())) {
      var pn = n.parentNode.nodeName; if (pn === 'SCRIPT' || pn === 'STYLE') continue;
      var b = blockOf(n); if (lastBlock !== null && b !== lastBlock) text += '\n'; lastBlock = b;
      nodes.push(n); starts.push(text.length); text += n.nodeValue;
    }
    // lower case and without accents ("perche" finds "perché"), one letter for one letter so positions stay right
    function low(x) { if (cs) return x; var r = ''; for (var i = 0; i < x.length; i++) { var c = x.charAt(i).toLowerCase();
        if (c.length !== 1) c = x.charAt(i); var d = c.normalize ? c.normalize('NFD').charAt(0) : c; r += /[a-z]/.test(d) ? d : c; } return r; }
    var hay = low(text), needle = low(q || ''), matches = [];
    if (needle.length) { var i = hay.indexOf(needle); while (i >= 0) { matches.push(i); i = hay.indexOf(needle, i + needle.length); } }
    var layer = findBoxes();
    if (!matches.length) { findState = null; return '0/0'; }
    var idx;
    if (findState && findState.q === needle && findState.cs === cs && findState.n === matches.length)
      idx = dir > 0 ? (findState.idx + 1) % matches.length : dir < 0 ? (findState.idx - 1 + matches.length) % matches.length : findState.idx;
    else idx = dir < 0 ? matches.length - 1 : 0;
    findState = { q: needle, cs: cs, idx: idx, n: matches.length };
    function at(off, end) { for (var k = 0; k < nodes.length; k++) { var len = nodes[k].nodeValue.length;
        if (off >= starts[k] && (end ? off <= starts[k] + len : off < starts[k] + len)) return [nodes[k], off - starts[k]]; } return null; }
    var current = null;
    matches.forEach(function (m, j) {
      var s = at(m, false), e = at(m + needle.length, true);
      if (!s || !e) return;
      var range = document.createRange(); range.setStart(s[0], s[1]); range.setEnd(e[0], e[1]);
      each(range.getClientRects(), function (rc) {
        if (rc.width < 1 && rc.height < 1) return;
        var p = toWorld(rc.left, rc.top), box = h('div');
        box.style.cssText = 'position:absolute;left:' + (p.x - 1) + 'px;top:' + (p.y - 1) + 'px;width:' + (rc.width / cam.z + 2) + 'px;height:'
          + (rc.height / cam.z + 2) + 'px;border-radius:3px;background:' + (j === idx ? 'rgba(255,140,0,.55)' : 'rgba(255,214,0,.45)')
          + ';box-shadow:' + (j === idx ? '0 0 0 2px #e67700' : 'none');
        layer.appendChild(box);
        if (j === idx && !current) current = { x: p.x, y: p.y, w: rc.width / cam.z, h: rc.height / cam.z, el: elOf(s[0]) };
      });
    });
    if (current) {
      // into view: the zoom stays unless the text would be too small to read
      var z = Math.max(goalFrom().z, 0.8), cx = current.x + current.w / 2, cy = current.y + current.h / 2;
      var sx = cx * cam.z + cam.x, sy = cy * cam.z + cam.y;
      if (dir !== 0 || sx < 60 || sy < 60 || sx > innerWidth - 60 || sy > innerHeight - 110 || z !== cam.z) {
        goal = { z: z, x: innerWidth / 2 - cx * z, y: (innerHeight - 50) / 2 - cy * z }; glide();
      }
    }
    return (idx + 1) + '/' + matches.length;
  };
  B.findClear = function () { findState = null; if (findLayer) findLayer.innerHTML = ''; };

  // The text of the board: the assistant reads it to choose where to put links
  B.plainText = function () { if (editing) stopEditing(); return els.innerText || ''; };
  // Links from the assistant ([{phrase, url}]): each phrase becomes a link where it is written, inside one piece of
  // text, as a whole word and not inside a link already. Nothing else changes: the text of the board is compared
  // before and after, and if it differs everything goes back. One step of undo. Returns how many were placed.
  B.addLinks = function (json) {
    if (editing) stopEditing();
    var list = JSON.parse(json), before = els.textContent, saved = snapshot(), placed = 0;
    var word = /[A-Za-z0-9À-ɏͰ-ϿЀ-ӿ]/;
    list.forEach(function (l) {
      if (!l.phrase || !/^https?:\/\//.test(l.url || '')) return;
      var walker = document.createTreeWalker(els, NodeFilter.SHOW_TEXT, null), node;
      while ((node = walker.nextNode())) {
        var parent = node.parentNode;
        if (!parent || (parent.closest && parent.closest('a, svg, style, script'))) continue;
        var t = node.nodeValue, i = t.indexOf(l.phrase);
        while (i >= 0) {
          var end = i + l.phrase.length;
          if ((i === 0 || !word.test(t.charAt(i - 1))) && (end === t.length || !word.test(t.charAt(end)))) break;
          i = t.indexOf(l.phrase, i + 1);
        }
        if (i < 0) continue;
        var range = document.createRange();
        range.setStart(node, i); range.setEnd(node, i + l.phrase.length);
        var a = document.createElement('a');
        a.setAttribute('href', l.url);
        range.surroundContents(a);
        placed++;
        return;
      }
    });
    if (els.textContent !== before) { restore(saved); return -1; }
    if (placed) commit();
    return placed;
  };

  function linkFromMenu(el) {
    showToast('Clicca sull\'elemento da collegare');
    var r = rectOf(el), c = toScreen(r.x + r.w / 2, r.y + r.h / 2);
    startLink(el.id, { clientX: c.x, clientY: c.y });
    // the line follows the mouse until a click
    var d = drag;
    d.up0 = d.up;
    drag = null;
    function mv(e) { d.move(e); }
    function dn(e) {
      if (e.button !== 0) return;
      e.preventDefault(); e.stopPropagation();
      document.removeEventListener('mousemove', mv, true); document.removeEventListener('mousedown', dn, true);
      d.up0(e); renderOverlay();
    }
    document.addEventListener('mousemove', mv, true); document.addEventListener('mousedown', dn, true);
  }

  var menuPoint = null, menuScreen = null;
  function onContext(e) {
    e.preventDefault();
    if (editing) {
      if (itemAt(e.target) === editing) { openMenu(textMenu(), e.clientX, e.clientY); return; }
      stopEditing();
    }
    menuPoint = toWorld(e.clientX, e.clientY); menuScreen = { x: e.clientX, y: e.clientY };
    var item = itemAt(e.target);
    if (item) {
      if (sel.indexOf(item) < 0) setSel([item]);
      openMenu(itemMenu(), e.clientX, e.clientY);
    } else {
      setSel([]);
      openMenu(boardMenu(), e.clientX, e.clientY);
    }
  }

  // ------------------------------------------------------------------ keys
  function onKey(e) {
    if (labelBox.classList.contains('show')) return;
    var k = e.key, ctrl = e.ctrlKey || e.metaKey;
    if (editing) {
      if (k === 'Escape') { e.preventDefault(); var el = editing; stopEditing(); setSel(el.parentNode ? [el] : []); return; }
      if (ctrl && !e.altKey) {
        var low = k.toLowerCase();
        if (low === 'b' || low === 'i' || low === 'u') { e.preventDefault(); exec({ b: 'bold', i: 'italic', u: 'underline' }[low]); return; }
        if (low === 'x' && e.shiftKey) { e.preventDefault(); exec('strikeThrough'); return; }
        if (low === 'k') { e.preventDefault(); askLink(); return; }
      }
      setTimeout(function () { routeAll(); renderOverlay(); }, 0);
      return;
    }
    if (menu.classList.contains('show') && k === 'Escape') { closeMenu(); return; }
    if (k === ' ') { if (!space) { space = true; viewport.classList.add('space'); } e.preventDefault(); return; }
    if (ctrl) {
      var c = k.toLowerCase();
      if (c === 'z' && !e.shiftKey) { e.preventDefault(); B.undo(); }
      else if ((c === 'z' && e.shiftKey) || c === 'y') { e.preventDefault(); B.redo(); }
      else if (c === 'a') { e.preventDefault(); selectAll(); }
      else if (c === 'd') { e.preventDefault(); duplicateSel(30); }
      else if (c === 'l' && e.shiftKey) { e.preventDefault(); toggleLock(); }
      else if (k === ']' || k === '}') { e.preventDefault(); order(e.shiftKey ? 'front' : 'up'); }
      else if (k === '[' || k === '{') { e.preventDefault(); order(e.shiftKey ? 'back' : 'down'); }
      else if (k === '0' && !e.shiftKey) { e.preventDefault(); zoomSmooth(1); }
      else if (k === '+' || k === '=') { e.preventDefault(); zoomSmooth(goalFrom().z * 1.2); }
      else if (k === '-') { e.preventDefault(); zoomSmooth(goalFrom().z / 1.2); }
      return;
    }
    if (e.altKey) return;
    if (k === 'Escape') { if (tool !== 'select') setTool('select'); else setSel([]); return; }
    if (k === 'Delete' || k === 'Backspace') { e.preventDefault(); deleteSel(); return; }
    if (k === 'Enter') { if (sel.length === 1) { e.preventDefault(); if (isLink(sel[0])) editLabel(sel[0]); else startEditing(sel[0], null); } return; }
    if (k.indexOf('Arrow') === 0 && sel.length) {
      e.preventDefault();
      var step = e.shiftKey ? 10 : 1, dx = k === 'ArrowLeft' ? -step : k === 'ArrowRight' ? step : 0, dy = k === 'ArrowUp' ? -step : k === 'ArrowDown' ? step : 0;
      sel.forEach(function (n) { if (isLink(n) || locked(n)) return; n.style.left = ((parseFloat(n.style.left) || 0) + dx) + 'px'; n.style.top = ((parseFloat(n.style.top) || 0) + dy) + 'px'; });
      routeAll(); renderOverlay();
      clearTimeout(onKey.t); onKey.t = setTimeout(commit, 400);
      return;
    }
    if (e.shiftKey && (k === '!' || e.code === 'Digit1')) { e.preventDefault(); fitAll(); return; }
    if (e.shiftKey && (k === '"' || k === '@' || e.code === 'Digit2')) { e.preventDefault(); fitSelection(); return; }
    var map = { v: 'select', h: 'hand', t: 'text', s: 'sticky', n: 'sticky', r: 'rect', o: 'ellipse', c: 'link', l: 'link', a: 'link', p: 'pen', m: 'marker', e: 'eraser' };
    var t = map[k.toLowerCase()];
    if (t && !e.shiftKey) { e.preventDefault(); setTool(t); return; }
    if (k.toLowerCase() === 'i' && !e.shiftKey) { e.preventDefault(); pendingPoint = null; send('image'); }
  }
  function onKeyUp(e) { if (e.key === ' ') { space = false; viewport.classList.remove('space'); } }

  function onWheel(e) {
    if (e.target.closest && (e.target.closest('.pm-menu') || e.target.closest('.pm-panel'))) return;
    e.preventDefault();
    closeMenu();
    if (e.ctrlKey || e.metaKey) {
      var dy = e.deltaMode === 1 ? e.deltaY * 30 : e.deltaY;
      zoomSmooth(goalFrom().z * Math.exp(-dy * 0.0022), e.clientX, e.clientY);
      return;
    }
    var mult = e.deltaMode === 1 ? 30 : 1, dx = e.deltaX * mult, dy2 = e.deltaY * mult;
    if (e.shiftKey && !dx) { dx = dy2; dy2 = 0; }
    panBy(dx, dy2);
  }

  function onDouble(e) {
    if (e.button !== 0 || tool !== 'select') return;
    var item = itemAt(e.target);
    if (editing && item === editing) return;
    if (item && isLink(item)) { setSel([item]); editLabel(item); return; }
    if (item && hasText(item)) { startEditing(item, e); return; }
    if (!item) { var p = toWorld(e.clientX, e.clientY); createAt('text', p, null); }
  }

  function updateHint() { if (hint) hint.classList.toggle('show', !els.children.length && !links.children.length); }

  // ------------------------------------------------------------------ load and save
  function clean(n) {
    n.classList.remove('editing'); n.classList.remove('hover'); n.classList.remove('drop'); n.classList.remove('sel');
    if (n.querySelectorAll) {
      each(n.querySelectorAll('[contenteditable]'), function (x) { x.removeAttribute('contenteditable'); });
      each(n.querySelectorAll('.hover,.editing,.drop'), function (x) { x.classList.remove('hover'); x.classList.remove('editing'); x.classList.remove('drop'); });
      each(n.querySelectorAll('[data-pm-dk]'), function (x) { x.removeAttribute('data-pm-dk'); });
      each(n.querySelectorAll('[data-img]'), function (x) { x.removeAttribute('data-img'); });
    }
    n.removeAttribute('data-pm-dk');
    if (!n.getAttribute('class')) n.removeAttribute('class');
    return n;
  }
  B.serialize = function () {
    var items = allEls().concat(allLinks());
    if (!items.length) return '';
    var r = contentRect(items), pad = 40, ox = Math.round(pad - r.x), oy = Math.round(pad - r.y);
    var out = allEls().map(function (n) { return clean(n.cloneNode(true)).outerHTML; }).join('');
    var lk = links.cloneNode(true);
    each(lk.querySelectorAll('.sel'), function (g) { g.classList.remove('sel'); });
    lk.setAttribute('style', 'position:absolute;left:0;top:0;width:1px;height:1px;overflow:visible');
    var cx = (cam.x - ox * cam.z), cy = (cam.y - oy * cam.z);
    return '<div id="pm-board" data-cam="' + [Math.round(cam.x), Math.round(cam.y), cam.z.toFixed(3)].join(',') + '" data-off="' + ox + ',' + oy + '"'
      + ' style="position:relative;width:' + Math.ceil(r.w + 2 * pad) + 'px;height:' + Math.ceil(r.h + 2 * pad) + 'px">'
      + '<div id="pm-world" style="position:absolute;left:' + ox + 'px;top:' + oy + 'px">' + out + lk.outerHTML + '</div></div>';
  };
  // mode: 'board' (a saved board), 'page' (a document written before boards: it becomes a page on the board),
  // 'seed' (a new document: the text of the post-it as a note)
  B.load = function (body, mode) {
    els.innerHTML = ''; links.innerHTML = '';
    sel = []; editing = null; imgs = {}; hist = []; hpos = -1;
    var camSaved = null;
    if (mode === 'board' && body) {
      var tmp = h('div'); tmp.innerHTML = body;
      var board = tmp.querySelector('#pm-board'), w = tmp.querySelector('#pm-world');
      if (w) {
        each(Array.prototype.slice.call(w.children), function (n) {
          if (n.id === 'pm-links') { each(Array.prototype.slice.call(n.children), function (g) { links.appendChild(g); }); }
          else if (n.classList && n.classList.contains('pm-el')) els.appendChild(n);
          else if (n.id === 'pm-els') each(Array.prototype.slice.call(n.children), function (c) { els.appendChild(c); });
        });
      }
      if (board && board.getAttribute('data-cam')) { var c = board.getAttribute('data-cam').split(','); camSaved = { x: +c[0], y: +c[1], z: +c[2] || 1 }; }
    } else if (mode === 'page' && body) {
      make('page', 0, 0, { html: body });
    } else if (mode === 'seed' && body) {
      var el = make('sticky', 0, 0, { html: body });
      el.style.width = '300px';
    }
    routeAll();
    if (camSaved && isFinite(camSaved.x)) { cam = camSaved; applyCam(); }
    else if (mode === 'page' && els.firstChild) {
      var r = rectOf(els.firstChild);
      cam = { z: 1, x: Math.round(innerWidth / 2 - (r.x + r.w / 2)), y: 40 - r.y };
      if (r.w + 80 > innerWidth) { cam.z = Math.max(.3, (innerWidth - 60) / (r.w + 40)); cam.x = Math.round(innerWidth / 2 - (r.x + r.w / 2) * cam.z); cam.y = 30; }
      applyCam();
    } else if (els.children.length) fitAll();
    else { cam = { x: innerWidth / 2, y: innerHeight / 2, z: 1 }; applyCam(); }
    // a document opens where it is, without gliding there
    if (goal) { cam = goal; goal = null; applyCam(); }
    commit();
    B.version = 0;
    updateHint();
    renderOverlay();
  };
  B.textCount = function () { var t = (els.innerText || '').trim(); return t.length ? t.split(/\s+/).length + ' ' + t.length : '0 0'; };
  B.setDark = function (on) {
    dark = on;
    document.documentElement.classList.toggle('dark', on);
    if (window.pmDark) window.pmDark(on);
  };
  B.setGrid = function (on) { grid = on; viewport.classList.toggle('grid', on); };
  B.fit = fitAll;
  B.selectTool = setTool;
  B.addAt = function (kind) { createAt(kind, toWorld(innerWidth / 2, innerHeight / 2), null); };

  // ------------------------------------------------------------------ start
  build();
  setTool('select');
  applyCam();
  viewport.addEventListener('mousedown', onDown);
  overlay.addEventListener('mousedown', function (e) { if (e.target === overlay) onDown(e); });
  document.addEventListener('mousemove', onMove);
  document.addEventListener('mouseup', onUp);
  viewport.addEventListener('dblclick', onDouble);
  document.addEventListener('contextmenu', function (e) {
    if (e.target.closest && e.target.closest('.pm-panel')) { e.preventDefault(); return; }
    onContext(e);
  });
  document.addEventListener('keydown', onKey);
  document.addEventListener('keyup', onKeyUp);
  document.addEventListener('wheel', onWheel, { passive: false });
  document.addEventListener('mouseleave', function () { mouse.inside = false; });
  document.addEventListener('mouseenter', function () { mouse.inside = true; });
  document.addEventListener('mousemove', function () { mouse.inside = true; }, true);
  document.addEventListener('click', function (e) { if (!e.target.closest || !e.target.closest('.pm-menu')) closeMenu(); if (!e.target.closest || !e.target.closest('.pm-palette')) closePalette(); });
  els.addEventListener('input', function () { changed(); routeAll(); renderOverlay(); });
  // a click on a link while not writing opens it in the browser
  els.addEventListener('click', function (e) {
    var a = e.target.closest && e.target.closest('a[href]');
    if (a && !editing) { e.preventDefault(); send('open', a.getAttribute('href')); }
  });
  window.addEventListener('resize', function () { renderOverlay(); });
})();
