// The public profile card at /u/<username>. The card comes from the profile-card Edge Function, which
// answers only for people who turned "Public card" on in Relay. Everyone else gets the plain invite.
// Everything is built with DOM calls (no innerHTML): the page's CSP allows no inline code or styles.
(() => {
  const API = 'https://mewtlobdjevshyhpsobp.supabase.co/functions/v1/profile-card';
  const SITE = 'https://relay-chat-1fg.pages.dev';
  // Family of each design: which builder draws it. Mirrors CardDesign in the app.
  const FAMILY = {
    mint: 'framed', code: 'framed', gold: 'metal', silver: 'metal', bloom: 'play', pop: 'play',
    ember: 'collector', tide: 'collector', grove: 'collector', rainbow: 'collector', goldholo: 'goldholo', aurora: 'aurora',
    crystal: 'crystal', neon: 'neon', opal: 'opal',
  };
  const DESIGNS = Object.keys(FAMILY);
  const SVG = 'http://www.w3.org/2000/svg';

  const $ = (id) => document.getElementById(id);
  const params = new URLSearchParams(location.search);
  const parts = location.pathname.split('/').filter(Boolean);
  const safeDecode = (v) => {
    try { return decodeURIComponent(v); } catch { return v; }
  };
  const raw = safeDecode(parts[1] || params.get('u') || '').trim().replace(/^@/, '').toLowerCase();
  const name = /^[a-z0-9_]{3,20}$/.test(raw) ? raw : null;
  const rawRef = (params.get('ref') || '').trim().replace(/^@/, '').toLowerCase();
  // Only honor ?ref= when it matches the profile card owner (prevents spoofing another user's card with an attacker's ref).
  const ref = /^[a-z0-9_]{3,20}$/.test(rawRef) && rawRef === name ? rawRef : null;
  const link = name ? `${SITE}/u/${name}${ref ? `?ref=${encodeURIComponent(ref)}` : ''}` : SITE;

  const stage = $('stage');
  const openBtn = $('openBtn');
  const copyBtn = $('copyBtn');
  const retryBtn = $('retryBtn');
  const downloadApkLink = $('downloadApkLink');

  // ---- Small DOM helpers ----
  function h(tag, cls, ...kids) {
    const el = document.createElement(tag);
    if (cls) el.className = cls;
    for (const kid of kids) if (kid != null) el.append(kid);
    return el;
  }
  function s(tag, attrs, ...kids) {
    const el = document.createElementNS(SVG, tag);
    for (const [k, v] of Object.entries(attrs || {})) el.setAttribute(k, String(v));
    for (const kid of kids) if (kid) el.append(kid);
    return el;
  }
  const text = (cls, value) => h('span', cls, value);
  const mark = (cls) => h('span', 'mark ' + (cls || ''));
  const linkLabel = (url) => url.replace(/^https:\/\//, '');

  function initials(full) {
    const words = String(full || '').trim().split(/\s+/).filter(Boolean).slice(0, 2);
    return words.map((w) => ([...w][0] || '').toUpperCase()).join('') || 'R';
  }

  function tick() {
    const seal = s('svg', { viewBox: '0 0 24 24', class: 'tick', role: 'img', 'aria-label': 'Verified' });
    const points = [];
    for (let i = 0; i < 16; i++) {
      const r = i % 2 ? 10.2 : 12;
      const a = (Math.PI * 2 * i) / 16;
      points.push(`${(12 + Math.cos(a) * r).toFixed(2)},${(12 + Math.sin(a) * r).toFixed(2)}`);
    }
    seal.append(s('polygon', { points: points.join(' '), fill: '#0095F6' }));
    seal.append(s('path', { d: 'M7.5 12.4l3 3 6-6.4', fill: 'none', stroke: '#fff', 'stroke-width': 2.2, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' }));
    return seal;
  }

  // The QR from the function, as one crisp path.
  function qrSvg(qr) {
    let d = '';
    qr.rows.forEach((row, y) => {
      for (let x = 0; x < row.length; x++) if (row[x] === '1') d += `M${x} ${y}h1v1h-1z`;
    });
    const svg = s('svg', { viewBox: `0 0 ${qr.size} ${qr.size}`, 'shape-rendering': 'crispEdges', role: 'img', 'aria-label': `QR code for ${link}` });
    svg.append(s('path', { d, fill: '#111318' }));
    return svg;
  }
  const qrTile = (card, cls) => h('div', 'qr ' + (cls || ''), qrSvg(card.qr));

  function photo(card, cls) {
    const box = h('div', 'photo ' + (cls || ''), text('initials', initials(card.displayName)));
    if (card.photo) {
      const img = new Image();
      img.alt = '';
      img.decoding = 'async';
      img.referrerPolicy = 'no-referrer';
      img.onerror = () => img.remove();
      img.src = card.photo;
      box.append(img);
    }
    return box;
  }

  const corners = (cls) => ['tl', 'tr', 'bl', 'br'].map((c) => h('i', `corner ${c} ${cls || ''}`));

  // ---- Team 1: Mint and Code ----
  function framed(card, mono) {
    const tag = h('div', 'tag', text('', '@' + card.username));
    if (!mono) tag.prepend(pointer());
    const bar = h('div', 'bar', text('name fit', card.displayName), card.verified ? tick() : null);
    const copy = h(
      'div',
      'copy',
      text('label', mono ? '//scan_me' : '◆  Scan to connect'),
      text('line', mono ? '({add me on Relay})' : 'Add me on Relay'),
      text('link', linkLabel(card.link)),
    );
    const qrBox = h('div', 'qr-box', qrTile(card), ...(mono ? [] : corners('small')));
    return [
      h('div', 'bg'),
      h('div', 'holo'),
      photo(card, 'window'),
      h('div', 'title', bar, ...(mono ? [] : corners())),
      tag,
      h('div', 'panel', h('div', 'box', qrBox, copy), ...(mono ? [] : corners('big'))),
      h('div', 'logo', mark('dark')),
    ];
  }

  function pointer() {
    const svg = s('svg', { viewBox: '0 0 20 20', class: 'pointer', 'aria-hidden': 'true' });
    svg.append(s('path', { d: 'M3 2L17 9L10.5 11L8 17.5Z', fill: '#C7B9FF', stroke: '#7C3DDD', 'stroke-width': 1.4, 'stroke-linejoin': 'round' }));
    return svg;
  }

  // ---- Team 2: Gold and Silver ----
  function metal(card) {
    return [
      h('div', 'bg'),
      h('div', 'sheen'),
      h(
        'div',
        'col',
        h('div', 'head', mark('ink'), text('name fit', card.displayName), card.verified ? tick() : null),
        h('div', 'shot', h('div', 'bevel', photo(card)), h('div', 'medal', mark('ink'))),
        h(
          'div',
          'panel',
          h('div', 'inner',
            text('title', 'Scan to connect'),
            h('div', 'rule'),
            h('div', 'row',
              qrTile(card),
              h('div', 'copy', text('user fit', '@' + card.username), text('line', 'Add me on Relay'), text('link', linkLabel(card.link))),
            ),
          ),
        ),
      ),
    ];
  }

  // ---- Personal: Bloom and Pop ----
  function play(card) {
    const shapes = s('svg', { viewBox: '0 0 330 512', class: 'shapes', 'aria-hidden': 'true', preserveAspectRatio: 'none' });
    const g = s('g', { class: 'fill' });
    for (let i = 0; i < 6; i++) {
      const a = ((i * 60 - 15) * Math.PI) / 180;
      g.append(s('circle', { cx: 162 + Math.cos(a) * 47.3, cy: 22 + Math.sin(a) * 47.3, r: 36 }));
    }
    g.append(s('circle', { cx: 162, cy: 22, r: 36 }));
    g.append(s('circle', { cx: 72, cy: 356, r: 50 }));
    g.append(s('ellipse', { cx: 72, cy: 356, rx: 80, ry: 16, transform: 'rotate(-25 72 356)', class: 'ring' }));
    g.append(s('path', { d: 'M240 537.5C142.5 477.5 172.5 402.5 240 443.75C307.5 402.5 337.5 477.5 240 537.5Z' }));
    shapes.append(g);

    const deco = s('svg', { viewBox: '0 0 330 512', class: 'deco', 'aria-hidden': 'true' });
    deco.append(s('path', { d: sparkle(267, 106, 32), class: 'spark' }));
    deco.append(s('path', { d: sparkle(278, 90, 16), class: 'spark-line' }));
    deco.append(s('path', { d: star(59, 291, 23, 11), class: 'star', transform: 'rotate(-15 59 291)' }));

    const pills = h('div', 'pills');
    if (card.verified) pills.append(h('span', 'pill', tick()));
    pills.append(h('span', 'pill', mark('dark')));

    const scan = h('div', 'scan', ...[0, 1, 2].map((i) => text(`s${i}`, 'SCAN')));
    return [
      h('div', 'bg'),
      shapes,
      pills,
      h('div', 'shadow'),
      h('div', 'frame', photo(card)),
      deco,
      text('first fit', card.displayName.toUpperCase()),
      text('last fit', ('@' + card.username).toUpperCase()),
      h(
        'div',
        'bottom',
        h('div', 'scanbox', h('div', 'paper', qrTile(card)), scan),
        h('div', 'facts',
          h('div', 'slider'),
          h('div', 'fact', text('label', 'Add me on Relay!'), text('user fit', '@' + card.username), text('link', linkLabel(card.link))),
        ),
      ),
    ];
  }

  function sparkle(x, y, size) {
    const c = size / 2;
    return `M${x + c} ${y}Q${x + c} ${y + c} ${x + size} ${y + c}Q${x + c} ${y + c} ${x + c} ${y + size}` +
      `Q${x + c} ${y + c} ${x} ${y + c}Q${x + c} ${y + c} ${x + c} ${y}Z`;
  }

  function star(cx, cy, outer, inner) {
    let d = '';
    for (let i = 0; i < 10; i++) {
      const r = i % 2 ? inner : outer;
      const a = ((-90 + i * 36) * Math.PI) / 180;
      d += `${i ? 'L' : 'M'}${(cx + Math.cos(a) * r).toFixed(2)} ${(cy + Math.sin(a) * r).toFixed(2)}`;
    }
    return d + 'Z';
  }

  // ---- Collector cards: Ember, Tide, Grove and Rainbow Holo ----
  const ELEMENT = { ember: 'flame', tide: 'drop', grove: 'leaf', rainbow: 'prism' };
  const ELEMENT_LABEL = { ember: 'Ember', tide: 'Tide', grove: 'Grove', rainbow: 'Prism' };
  function glyph(kind, cls) {
    const svg = s('svg', { viewBox: '0 0 24 24', class: 'glyph ' + (cls || ''), 'aria-hidden': 'true' });
    let d;
    if (kind === 'flame') d = 'M12 2C21 10 20.5 21.5 12 22C3.5 21.5 4 13 9 9.2C9.8 12.6 11.4 12.6 12 2Z';
    else if (kind === 'drop') d = 'M12 2C15.5 6 20 10.5 20 15.5A8 8 0 0 1 4 15.5C4 10.5 8.5 6 12 2Z';
    else if (kind === 'leaf') d = 'M3.5 20.5C2 9 9 2.5 21 3C21.5 15 15 21.5 3.5 20.5Z';
    else {
      const pts = [];
      for (let i = 0; i < 8; i++) {
        const a = -Math.PI / 2 + (i * Math.PI) / 4;
        const r = i % 2 ? 4.2 : 10;
        pts.push(`${(12 + Math.cos(a) * r).toFixed(2)} ${(12 + Math.sin(a) * r).toFixed(2)}`);
      }
      d = 'M' + pts.join('L') + 'Z';
    }
    svg.append(s('path', { d, fill: 'currentColor' }));
    return svg;
  }
  const emblem = (kind) => h('span', 'emblem', glyph(kind));
  const cell = (label, value) => h('div', 'cell', text('k', label), text('v', value));

  function collector(card, design) {
    const kind = ELEMENT[design];
    const holo = design === 'rainbow';
    return [
      h('div', 'frame'),
      h('div', 'face', glyph(kind, 'g1'), glyph(kind, 'g2'), glyph(kind, 'g3')),
      holo ? h('div', 'foil') : null,
      h('div', 'head', text('name fit', card.displayName), card.verified ? tick() : null, h('span', 'grow'), text('type', ELEMENT_LABEL[design].toUpperCase()), emblem(kind)),
      h('div', 'art', photo(card), holo ? h('div', 'art-foil') : null),
      h('div', 'strip', text('fit', `@${card.username} · Relay member`)),
      h(
        'div',
        'move',
        h('div', 'copy',
          h('div', 'cost', emblem(kind), emblem(kind), emblem(kind)),
          text('title', 'Scan to connect'),
          text('line', 'Point a camera at the code to add me on Relay.'),
          text('link fit', linkLabel(card.link)),
        ),
        h('div', 'qr-wrap', qrTile(card)),
      ),
      h(
        'div',
        'foot',
        h('div', 'cells', cell('SET', 'Relay'), cell('TYPE', ELEMENT_LABEL[design]), cell('RARITY', holo ? 'Holo rare' : 'Rare')),
        h('div', 'base', mark('ink'), text('set', 'RELAY COLLECTION'), h('span', 'grow'), text('rarity', holo ? '★ H' : design === 'grove' ? '◆◆' : '◆')),
      ),
      holo ? h('div', 'shine') : null,
    ];
  }

  // ---- Gold Holo: full art in a gold foil frame ----
  function goldHolo(card) {
    return [
      photo(card, 'full'),
      h('div', 'shade'),
      h('div', 'gwash'),
      h('div', 'gframe'),
      h('div', 'gline'),
      ...['tl', 'tr', 'bl', 'br'].map((c) => h('i', 'gem ' + c)),
      h('div', 'plate', text('name fit', card.displayName), card.verified ? tick() : null),
      h(
        'div',
        'gpanel',
        h('div', 'copy', text('kicker', 'GOLD HOLO'), text('user fit', '@' + card.username), text('line', 'Scan to add me on Relay'), text('link fit', linkLabel(card.link))),
        h('div', 'medal', qrTile(card)),
      ),
      h('div', 'gfoot', text('', '◆  RELAY COLLECTION  ·  ★ GOLD  ◆')),
      h('div', 'shine'),
    ];
  }

  // ---- Aurora Holo: a night sky with aurora ribbons ----
  function aurora(card) {
    const sky = s('svg', { viewBox: '0 0 330 512', class: 'sky', 'aria-hidden': 'true', preserveAspectRatio: 'none' });
    const defs = s('defs');
    const hues = ['#22d3ee', '#3b82f6', '#a855f7', '#f472b6', '#22d3ee'];
    [0, 1].forEach((n) => {
      const g = s('linearGradient', { id: 'aur' + n, x1: 0, x2: 1, y1: 0, y2: 0 });
      hues.slice(n).forEach((c, i, all) => g.append(s('stop', { offset: (i / (all.length - 1)).toFixed(2), 'stop-color': c })));
      defs.append(g);
    });
    sky.append(defs);
    for (let i = 0; i < 46; i++) {
      sky.append(s('circle', { cx: (i * 73) % 330, cy: (i * 131) % 512, r: 0.6 + (i % 3) * 0.35, fill: '#fff', 'fill-opacity': 0.35 + (i % 4) * 0.12 }));
    }
    for (let band = 0; band < 3; band++) {
      const baseY = 110 + band * 70;
      const amp = 26 - band * 5;
      for (let layer = 0; layer < 4; layer++) {
        const thick = 34 - layer * 7;
        const top = [];
        const bottom = [];
        for (let k = 0; k <= 24; k++) {
          const x = (330 * k) / 24;
          const y = baseY + amp * Math.sin((k / 24) * Math.PI * 2 * 1.2 + band * 1.3);
          top.push(`${x.toFixed(1)} ${(y - thick).toFixed(1)}`);
          bottom.unshift(`${x.toFixed(1)} ${(y + thick * 0.4).toFixed(1)}`);
        }
        sky.append(s('path', { d: 'M' + top.join('L') + 'L' + bottom.join('L') + 'Z', fill: `url(#aur${band % 2})`, 'fill-opacity': (0.1 + layer * 0.05).toFixed(2) }));
      }
    }
    return [
      h('div', 'night'),
      sky,
      h('div', 'grid'),
      h('div', 'ring'),
      photo(card, 'orb'),
      h('div', 'who', h('div', 'nm', text('name fit', card.displayName), card.verified ? tick() : null), text('user', '@' + card.username)),
      h('div', 'rule'),
      h(
        'div',
        'glass',
        h('div', 'qr-wrap', qrTile(card)),
        h('div', 'copy', text('kicker', 'SCAN'), text('line', 'Connect with me on Relay'), text('link fit', linkLabel(card.link))),
      ),
      h('div', 'afoot', mark('light'), text('', 'RELAY COLLECTION  ·  ★ AURORA')),
      h('div', 'edge'),
      h('div', 'shine'),
    ];
  }

  const nameRow = (card) => h('div', 'nm', text('name fit', card.displayName), card.verified ? tick() : null);
  const holoFoot = (label) => h('div', 'hfoot', mark('light'), text('', `RELAY COLLECTION  ·  ★ ${label}`));
  const scanCopy = (kicker, card, lead) =>
    h('div', 'copy', text('kicker', kicker), text('title', lead), text('line', 'Add me on Relay'), text('link fit', linkLabel(card.link)));
  const PRISM = ['#ff6b8b', '#ffb36b', '#fff27a', '#7cffb2', '#6be4ff', '#8c8bff', '#e38bff'];

  // ---- Crystal Holo: ice facets and a hexagon photo ----
  function crystal(card) {
    const svg = s('svg', { viewBox: '0 0 330 512', class: 'facets', 'aria-hidden': 'true', preserveAspectRatio: 'none' });
    const cw = 55, ch = 51.2;
    for (let r = 0; r < 10; r++) for (let c = 0; c < 6; c++) {
      const x = c * cw, y = r * ch, flip = (r + c) % 2 === 0;
      const a = flip ? `M${x} ${y}H${x + cw}L${x} ${y + ch}Z` : `M${x} ${y}H${x + cw}V${y + ch}Z`;
      const b = flip ? `M${x + cw} ${y}V${y + ch}H${x}Z` : `M${x} ${y}L${x + cw} ${y + ch}H${x}Z`;
      svg.append(s('path', { d: a, fill: PRISM[(r * 3 + c * 5) % 7], 'fill-opacity': (0.1 + ((r * 7 + c * 3) % 5) * 0.03).toFixed(2), stroke: '#fff', 'stroke-opacity': 0.45, 'stroke-width': 0.7 }));
      svg.append(s('path', { d: b, fill: '#fff', 'fill-opacity': (0.1 + ((r * 5 + c * 7) % 4) * 0.06).toFixed(2) }));
    }
    return [
      h('div', 'frame'),
      h('div', 'ice', svg),
      h('div', 'glow'),
      h('div', 'hex', photo(card)),
      h('div', 'bar', nameRow(card), text('user', '@' + card.username)),
      h('div', 'panel', h('div', 'qr-wrap', qrTile(card)), scanCopy('CRYSTAL HOLO', card, 'Scan to connect')),
      holoFoot('CRYSTAL'),
      h('div', 'shine'),
    ];
  }

  // ---- Neon Holo: a synthwave sun and a grid floor ----
  function neon(card) {
    const svg = s('svg', { viewBox: '0 0 330 512', class: 'scene', 'aria-hidden': 'true', preserveAspectRatio: 'none' });
    const defs = s('defs');
    const sun = s('linearGradient', { id: 'neonSun', x1: 0, x2: 0, y1: 0, y2: 1 });
    [['0', '#ffe66d'], ['0.5', '#ff7a59'], ['1', '#ff2bd6']].forEach(([o, c]) => sun.append(s('stop', { offset: o, 'stop-color': c })));
    const clip = s('clipPath', { id: 'neonDisc' }, s('circle', { cx: 165, cy: 160, r: 120 }));
    defs.append(sun, clip);
    svg.append(defs);
    svg.append(s('circle', { cx: 165, cy: 160, r: 120, fill: 'url(#neonSun)' }));
    const stripes = s('g', { 'clip-path': 'url(#neonDisc)' });
    for (let i = 0; i < 7; i++) stripes.append(s('rect', { x: 45, y: 172 + i * 16.8, width: 240, height: 1.5 + i * 1.3, fill: '#2a0845' }));
    svg.append(stripes);
    svg.append(s('rect', { x: 0, y: 300, width: 330, height: 212, fill: '#0b0221' }));
    for (let i = -9; i <= 9; i++) svg.append(s('line', { x1: 165, y1: 300, x2: 165 + i * 60, y2: 512, stroke: '#ff2bd6', 'stroke-opacity': 0.55, 'stroke-width': 1.2 }));
    for (let i = 1; i < 10; i++) {
      const t = i / 10, y = 300 + 212 * t * t;
      svg.append(s('line', { x1: 0, y1: y, x2: 330, y2: y, stroke: '#ff2bd6', 'stroke-opacity': (0.25 + 0.5 * t).toFixed(2), 'stroke-width': 1.2 }));
    }
    svg.append(s('line', { x1: 0, y1: 300, x2: 330, y2: 300, stroke: '#2ef2ff', 'stroke-width': 1.6 }));
    return [
      h('div', 'sky'),
      svg,
      h('div', 'tube'),
      photo(card, 'pic'),
      h('div', 'who', nameRow(card), text('user', '@' + card.username)),
      h('div', 'panel', h('div', 'qr-wrap', qrTile(card)), scanCopy('NEON HOLO', card, 'Scan to connect')),
      holoFoot('NEON'),
      h('div', 'shine'),
    ];
  }

  // ---- Opal Holo: a pastel sunburst and an arched photo ----
  function opal(card) {
    const svg = s('svg', { viewBox: '0 0 330 512', class: 'burst', 'aria-hidden': 'true', preserveAspectRatio: 'none' });
    const pastels = ['#ffd1e8', '#d6f5e8', '#e2d9ff', '#ffe6cc', '#cdebff'];
    const cx = 165, cy = 160, far = 700;
    for (let i = 0; i < 36; i++) {
      const a0 = (i * 2 * Math.PI) / 36, a1 = ((i + 1) * 2 * Math.PI) / 36;
      const d = `M${cx} ${cy}L${(cx + far * Math.cos(a0)).toFixed(1)} ${(cy + far * Math.sin(a0)).toFixed(1)}L${(cx + far * Math.cos(a1)).toFixed(1)} ${(cy + far * Math.sin(a1)).toFixed(1)}Z`;
      svg.append(s('path', { d, fill: pastels[i % 5], 'fill-opacity': 0.8 }));
    }
    for (let r = 14; r < far; r += 14) svg.append(s('circle', { cx, cy, r, fill: 'none', stroke: '#fff', 'stroke-opacity': 0.28, 'stroke-width': 1 }));
    return [
      h('div', 'frame'),
      h('div', 'face', svg),
      h('div', 'arch', photo(card)),
      h('div', 'ribbon', nameRow(card)),
      h('div', 'panel', h('div', 'copy', text('kicker', 'OPAL HOLO'), text('user fit', '@' + card.username), text('line', 'Scan to add me on Relay'), text('link fit', linkLabel(card.link))), h('div', 'qr-wrap', qrTile(card))),
      holoFoot('OPAL'),
      h('div', 'shine'),
    ];
  }

  // Shrinks one-line text until it fits, like the app's auto-sizing names.
  function fitAll(root) {
    root.querySelectorAll('.fit').forEach((el) => {
      const base = parseFloat(getComputedStyle(el).fontSize);
      let size = base;
      while (el.scrollWidth > el.clientWidth + 1 && size > base * 0.4) {
        size *= 0.92;
        el.style.fontSize = size + 'px';
      }
    });
  }

  let activeCardEl = null;
  window.addEventListener('resize', () => {
    if (!activeCardEl) return;
    activeCardEl.querySelectorAll('.fit').forEach((f) => (f.style.fontSize = ''));
    fitAll(activeCardEl);
  });

  function renderCard(card) {
    const design = DESIGNS.includes(card.design) ? card.design : 'mint';
    const family = FAMILY[design];
    const parts =
      family === 'framed' ? framed(card, design === 'code')
        : family === 'metal' ? metal(card)
          : family === 'play' ? play(card)
            : family === 'collector' ? collector(card, design)
              : family === 'goldholo' ? goldHolo(card)
                : family === 'crystal' ? crystal(card)
                  : family === 'neon' ? neon(card)
                    : family === 'opal' ? opal(card)
                      : aurora(card);
    const holo = ['rainbow', 'goldholo', 'aurora', 'crystal', 'neon', 'opal'].includes(design);
    const el = h('article', `tc tc-${family} tc-${design}${holo ? ' tc-holo' : ''}`, ...parts);
    el.setAttribute('aria-label', `${card.displayName} (@${card.username}) on Relay`);
    const wrap = h('div', 'tc-wrap', el);
    stage.replaceChildren(wrap);
    activeCardEl = el;
    fitAll(el);
  }

  // ---- Page states ----
  function showInvite(lead) {
    activeCardEl = null;
    stage.replaceChildren();
    stage.hidden = true;
    if (lead) $('lead').textContent = lead;
  }

  function showError() {
    activeCardEl = null;
    stage.hidden = false;
    stage.replaceChildren(h('p', 'status error', "Couldn't load this card. Check your connection and try again."));
    retryBtn.hidden = false;
  }

  async function load() {
    retryBtn.hidden = true;
    stage.hidden = false;
    stage.replaceChildren(h('div', 'tc-wrap', h('div', 'tc tc-skeleton')), h('p', 'status', 'Loading card…'));
    try {
      const query = `${API}?u=${encodeURIComponent(name)}${ref ? `&ref=${encodeURIComponent(ref)}` : ''}`;
      const response = await fetch(query, { headers: { accept: 'application/json' } });
      if (response.status === 404) {
        return showInvite(ref
          ? `Join Relay via @${ref}'s invite — you both automatically get 50 ★ bonus Stars! Tap below if you have Relay, or download the APK first.`
          : 'Tap below to add them directly in Relay.');
      }
      if (!response.ok) return showError();
      const card = await response.json();
      if (!card || typeof card.username !== 'string' || typeof card.displayName !== 'string' || !card.qr || !Array.isArray(card.qr.rows)) return showError();
      renderCard(card);
      document.title = `${card.displayName} (@${card.username}) on Relay`;
      $('handle').textContent = card.displayName;
      $('lead').textContent = ref
        ? `@${card.username} invited you — join Relay and you both automatically get 50 ★ bonus Stars!`
        : `@${card.username} · Scan the card in Relay or tap below to add them.`;
    } catch {
      showError();
    }
  }

  let copyTimer = null;
  copyBtn.addEventListener('click', async () => {
    clearTimeout(copyTimer);
    try {
      await navigator.clipboard.writeText(link);
      copyBtn.textContent = 'Copied';
      copyTimer = setTimeout(() => (copyBtn.textContent = 'Copy link'), 1800);
    } catch {
      copyBtn.textContent = link;
      copyTimer = setTimeout(() => (copyBtn.textContent = 'Copy link'), 6000);
    }
  });
  retryBtn.addEventListener('click', load);

  if (name) {
    $('handle').textContent = '@' + name;
    openBtn.href = 'relay://add/' + encodeURIComponent(name) + (ref ? '?ref=' + encodeURIComponent(ref) : '');
    if (ref) {
      openBtn.textContent = 'Open in Relay & claim 50 ★';
      if (downloadApkLink) downloadApkLink.href = '/?ref=' + encodeURIComponent(ref);
    }
    document.title = '@' + name + ' on Relay';
    load();
  } else {
    $('handle').textContent = 'Relay';
    openBtn.href = '/';
    openBtn.textContent = 'Download Relay';
    copyBtn.hidden = true;
    showInvite("That link doesn't look right. Get Relay and add friends by username.");
  }
})();
