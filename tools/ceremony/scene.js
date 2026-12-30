// Сцена церемонии: одна и та же логика расписания для картинки (браузер) и звука (node).
(function (root) {
  const W = 1080, H = 1080;
  const clamp = (x, a = 0, b = 1) => Math.max(a, Math.min(b, x));
  const lerp = (a, b, k) => a + (b - a) * k;
  const easeOut = k => 1 - Math.pow(1 - clamp(k), 3);
  const easeIO = k => { k = clamp(k); return k < .5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2; };
  const back = k => { k = clamp(k) - 1; return 1 + 2.7 * k * k * k + 1.7 * k * k; };
  function rng(str) {
    let h = 2166136261;
    for (const c of str) { h ^= c.charCodeAt(0); h = Math.imul(h, 16777619); }
    return () => { h |= 0; h = h + 0x6D2B79F5 | 0; let t = Math.imul(h ^ h >>> 15, 1 | h); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; };
  }

  /** Расписание: кто и когда вылетает. winners — индексы победителей (1 или 2 при ничьей). */
  function schedule(n, winners, seed, tail = 8) {
    const r = rng(seed), all = [...Array(n).keys()];
    const others = all.filter(i => !winners.includes(i)).sort(() => 0).map(i => [r(), i]).sort((a, b) => a[0] - b[0]).map(x => x[1]);
    const finalists = winners.length > 1 ? winners.slice() : winners.concat(others.length ? [others.pop()] : []);
    if (r() < .5) finalists.reverse();
    const S = { n, winners, finalists, hops: [], elims: [], cardsIn: 3.4 };
    let t = 5.9, alive = all.slice(), prev = -1;
    others.forEach((out, k) => {
      let step = .10, hops = 5 + Math.floor(r() * 3) + (k === others.length - 1 ? 2 : 0);
      for (let h = 0; h < hops; h++) {
        let c;
        if (h === hops - 1) c = out;
        else do { c = alive[Math.floor(r() * alive.length)]; } while ((c === prev || (h === hops - 2 && c === out)) && alive.length > 2);
        S.hops.push({ t, i: c }); prev = c; t += step; step *= 1.27;
      }
      t += .22; S.elims.push({ t, i: out }); t += .75;
      alive = alive.filter(x => x !== out);
    });
    S.final = t + .1; t = S.final + 1.5;
    let step = .13, cur = 0;
    if (finalists.length > 1) while (step < 1.05) { S.hops.push({ t, i: finalists[cur], fin: true }); cur ^= 1; t += step; step *= 1.21; }
    S.black = t + .35; S.reveal = S.black + 1.7; S.end = S.reveal + tail; S.salvos = [0, 2.6]; for (let q = 5.6; q < tail - 2.5; q += 2.9) S.salvos.push(q);
    return S;
  }

  function make(ctx, D) {
    const { theme, players, winners, year } = D, P = theme === 'pidor';
    const S = schedule(players.length, winners, D.seed, D.tail), n = players.length;
    const RB = ['#ff3b5c', '#ff9f1c', '#ffe14d', '#37e07b', '#2fb4ff', '#a05bff'];
    const GOLD = ['#fff6cf', '#ffd76a', '#f0a92b', '#fff0b0', '#c77d12'];
    const cols = n <= 4 ? 2 : n <= 9 ? 3 : 4, rows = Math.ceil(n / cols);
    const size = Math.min(290, 900 / cols, 760 / rows);
    const FT = P ? '"Impact","Arial Black",sans-serif' : 'Georgia,"Times New Roman",serif';
    const home = i => {
      const row = Math.floor(i / cols), inRow = Math.min(cols, n - row * cols), c = i % cols;
      return { x: W / 2 + (c - (inRow - 1) / 2) * (size + 38), y: 575 + (row - (rows - 1) / 2) * (size + 66) };
    };
    const r0 = rng('fx' + D.seed);
    const conf = [...Array(260)].map(() => ({ a: r0() * Math.PI * 2, v: 350 + r0() * 1150, s: 9 + r0() * 17, w: r0() * 10, c: Math.floor(r0() * 6), d: r0() * .5, k: r0() }));
    const dust = [...Array(70)].map(() => ({ x: r0() * W, y: r0() * H, v: 8 + r0() * 26, s: 1 + r0() * 2.6, p: r0() * 6 }));

    function fit(text, max, px, weight = '') { let s = px; do { ctx.font = `${weight} ${s}px ${FT}`; s -= 2; } while (ctx.measureText(text).width > max && s > 16); }
    function gold(y0, y1) { const g = ctx.createLinearGradient(0, y0, 0, y1); g.addColorStop(0, '#fffbe0'); g.addColorStop(.45, '#ffd45e'); g.addColorStop(.55, '#d9921a'); g.addColorStop(1, '#ffeaa0'); return g; }
    function rainbow(x0, x1, sh = 0) { const g = ctx.createLinearGradient(x0, 0, x1, 0); for (let i = 0; i <= 6; i++) g.addColorStop(i / 6, RB[(i + Math.floor(sh)) % 6]); return g; }
    function title(text, y, px, o = {}) {
      ctx.save(); ctx.globalAlpha = o.a ?? 1; ctx.translate(W / 2, y); ctx.scale(o.s ?? 1, o.s ?? 1);
      ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; fit(text, o.max ?? 980, px, P ? '' : 'bold');
      ctx.lineJoin = 'round'; ctx.lineWidth = px * .13; ctx.strokeStyle = 'rgba(0,0,0,.75)'; ctx.strokeText(text, 0, 0);
      ctx.shadowColor = o.glow ?? 'transparent'; ctx.shadowBlur = o.glow ? 34 : 0;
      ctx.fillStyle = o.fill ?? '#fff'; ctx.fillText(text, 0, 0); ctx.restore();
    }
    function avatar(p, x, y, r, o = {}) {
      ctx.save(); ctx.beginPath(); ctx.arc(x, y, r, 0, 7); ctx.clip();
      if (p.img) ctx.drawImage(o.gray ? p.gray : p.img, x - r, y - r, 2 * r, 2 * r);
      else {
        const g = ctx.createRadialGradient(x - r * .4, y - r * .5, r * .1, x, y, r * 1.25), h = p.hue;
        const sat = o.gray ? 0 : 75; g.addColorStop(0, `hsl(${h},${sat}%,68%)`); g.addColorStop(1, `hsl(${(h + 45) % 360},${sat}%,24%)`);
        ctx.fillStyle = g; ctx.fillRect(x - r, y - r, 2 * r, 2 * r);
        ctx.strokeStyle = 'rgba(255,255,255,.22)'; ctx.lineWidth = r * .035; ctx.beginPath(); ctx.arc(x, y, r * .84, 0, 7); ctx.stroke();
        ctx.fillStyle = '#fff'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; ctx.shadowColor = 'rgba(0,0,0,.45)'; ctx.shadowBlur = r * .12;
        ctx.font = `bold ${r * 1.12}px "Arial Black",Arial`; ctx.fillText(p.name[0].toUpperCase(), x, y + r * .06);
      }
      ctx.restore();
    }
    function box(x, y, w, h, r) { ctx.beginPath(); ctx.roundRect(x, y, w, h, r); }

    function backdrop(t) {
      const g = ctx.createRadialGradient(W / 2, H * .45, 60, W / 2, H / 2, 860);
      if (P) { g.addColorStop(0, '#1b2450'); g.addColorStop(1, '#04050f'); } else { g.addColorStop(0, '#5a0f22'); g.addColorStop(1, '#120207'); }
      ctx.fillStyle = g; ctx.fillRect(0, 0, W, H);
      if (P) {
        ctx.strokeStyle = 'rgba(110,150,255,.09)'; ctx.lineWidth = 2; ctx.beginPath();
        for (let i = -1; i < 19; i++) { const q = i * 62 + (t * 14 % 62); ctx.moveTo(q, 0); ctx.lineTo(q, H); ctx.moveTo(0, q); ctx.lineTo(W, q); } ctx.stroke();
        const on = Math.sin(t * 5.5);
        [[0, '255,30,60', clamp(on)], [W, '30,90,255', clamp(-on)]].forEach(([x, c, a]) => { const q = ctx.createRadialGradient(x, 0, 0, x, 0, 950); q.addColorStop(0, `rgba(${c},${.6 * a})`); q.addColorStop(1, `rgba(${c},0)`); ctx.fillStyle = q; ctx.fillRect(0, 0, W, H); });
      } else {
        ctx.globalCompositeOperation = 'lighter';
        [-1, 1].forEach(s => { const a = Math.sin(t * .8 + s) * .28 + s * .32, x = W / 2 + s * 420; ctx.save(); ctx.translate(x, -60); ctx.rotate(-a); const q = ctx.createLinearGradient(0, 0, 0, 1300); q.addColorStop(0, 'rgba(255,215,120,.34)'); q.addColorStop(1, 'rgba(255,215,120,0)'); ctx.fillStyle = q; ctx.beginPath(); ctx.moveTo(-25, 0); ctx.lineTo(25, 0); ctx.lineTo(210, 1300); ctx.lineTo(-210, 1300); ctx.fill(); ctx.restore(); });
        ctx.globalCompositeOperation = 'source-over';
      }
      for (const d of dust) { ctx.globalAlpha = .25 + .25 * Math.sin(t * 2 + d.p); ctx.fillStyle = P ? '#9db8ff' : '#ffd98a'; ctx.beginPath(); ctx.arc(d.x, (d.y - d.v * t % H + H) % H, d.s, 0, 7); ctx.fill(); } ctx.globalAlpha = 1;
    }
    function curtains(k) { // k: 0 закрыто, 1 открыто
      if (k >= 1) return; const w = W / 2 * (1 - easeIO(k)) + 8;
      [0, 1].forEach(s => { for (let i = 0; i < 9; i++) { const fw = w / 9, x = s ? W - w + i * fw : i * fw, g = ctx.createLinearGradient(x, 0, x + fw, 0); g.addColorStop(0, '#4a0412'); g.addColorStop(.5, '#c01f3e'); g.addColorStop(1, '#3a030e'); ctx.fillStyle = g; ctx.fillRect(x, 0, fw + 1, H); } });
    }
    const outAt = i => { const e = S.elims.find(e => e.i === i); return e ? e.t : 1e9; };

    function card(i, t) {
      const p = players[i], h = home(i), q = outAt(i), fi = S.finalists.indexOf(i);
      const kin = back((t - S.cardsIn - i * .13) / .6); if (t < S.cardsIn + i * .13) return;
      let x = lerp(i % 2 ? W + 350 : -350, h.x, kin), y = h.y, s = 1, a = 1, rot = lerp(i % 2 ? .8 : -.8, 0, kin);
      const kf = easeIO((t - S.final) / .9);
      if (fi >= 0 && t > S.final) { x = lerp(h.x, S.finalists.length > 1 ? W / 2 + (fi ? 255 : -255) : W / 2, kf); y = lerp(h.y, 590, kf); s = lerp(1, 445 / size, kf) * (1 + .025 * Math.max(0, Math.sin(t * 7.5)) * kf); }
      const cur = [...S.hops].reverse().find(o => o.t <= t), lit = cur && cur.i === i && t < S.black && t < q + .1 && !(t > S.final && !cur.fin);
      if (t > q) { const k = t - q; a = lerp(1, .26, clamp((k - .5) / .5)); rot = -.06 * clamp(k * 3); s *= lerp(1, .9, clamp((k - .5) / .5)); if (t > S.final) a *= 1 - kf; if (a <= .01) return; }
      ctx.save(); ctx.globalAlpha = a; ctx.translate(x, y); ctx.rotate(rot); ctx.scale(s * (lit ? 1.07 : 1), s * (lit ? 1.07 : 1));
      const w = size, hh = size + 46; ctx.shadowColor = lit ? (P ? '#ff2d55' : '#ffd45e') : 'rgba(0,0,0,.6)'; ctx.shadowBlur = lit ? 60 : 22;
      ctx.fillStyle = P ? (lit ? '#33203f' : '#141a35') : (lit ? '#57231c' : '#2b0a12'); box(-w / 2, -hh / 2, w, hh, 26); ctx.fill(); ctx.shadowBlur = 0;
      ctx.lineWidth = lit ? 9 : 4; ctx.strokeStyle = lit ? (P ? '#ff3b5c' : '#ffe08a') : (P ? 'rgba(130,160,255,.45)' : 'rgba(255,205,100,.45)'); ctx.stroke();
      avatar(p, 0, -28, w * .36, { gray: t > q + .45 });
      ctx.fillStyle = '#fff'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; fit(p.name, w - 34, 40, P ? '' : 'bold'); ctx.fillText(p.name, 0, hh / 2 - 38);
      if (t > q) { const k = clamp((t - q) / .16), z = lerp(3, 1, k); ctx.rotate(-.24); ctx.scale(z, z); ctx.globalAlpha = Math.min(1, k * 1.2) * (t > q + 1 ? .8 : 1); const tx = P ? 'АЛИБИ' : 'МИМО', c = P ? '#46ff9a' : '#ffd45e'; ctx.font = `${P ? '' : 'bold '}${w * .25}px ${FT}`; const m = ctx.measureText(tx).width / 2 + 16; ctx.fillStyle = 'rgba(0,0,0,.55)'; box(-m, -w * .17, m * 2, w * .32, 12); ctx.fill(); ctx.strokeStyle = c; ctx.lineWidth = 7; ctx.stroke(); ctx.fillStyle = c; ctx.fillText(tx, 0, 0); }
      if (lit && P) { ctx.strokeStyle = '#ff3b5c'; ctx.lineWidth = 6; const r = w * .43; ctx.beginPath(); ctx.arc(0, -28, r, 0, 7); for (let j = 0; j < 4; j++) { const b = j * Math.PI / 2; ctx.moveTo(Math.cos(b) * r * .82, -28 + Math.sin(b) * r * .82); ctx.lineTo(Math.cos(b) * r * 1.16, -28 + Math.sin(b) * r * 1.16); } ctx.stroke(); }
      ctx.restore();
    }

    function intro(t) {
      const L = P ? ['ФЕДЕРАЛЬНЫЙ РОЗЫСК', `ДЕЛО № ${year}`, 'ГЛАВНЫЙ ПИДОР ГОДА'] : ['ЦЕРЕМОНИЯ НАГРАЖДЕНИЯ', String(year), 'КРАСАВЧИК ГОДА'];
      const out = 1 - clamp((t - 3) / .4); if (out <= 0) return;
      const a = i => clamp((t - .15 - i * .55) / .22) * out, z = i => lerp(1.9, 1, easeOut((t - .15 - i * .55) / .3));
      title(L[0], 380, 92, { a: a(0), s: z(0), fill: P ? '#fff' : gold(-45, 45) });
      title(L[1], 545, P ? 130 : 210, { a: a(1), s: z(1), fill: P ? '#ff3b5c' : gold(-100, 100), glow: P ? '#ff1f4b' : '#ffb52e' });
      title(L[2], 720, 104, { a: a(2), s: z(2), fill: P ? rainbow(-430, 430, t * 6) : gold(-50, 50), glow: P ? '#a05bff' : undefined });
    }
    function reveal(t) {
      const k = t - S.reveal; ctx.fillStyle = P ? '#12062e' : '#2a0508'; ctx.fillRect(0, 0, W, H);
      const cx = W / 2, cy = 470; ctx.save(); ctx.translate(cx, cy); ctx.rotate(k * .28);
      const m = 24; for (let i = 0; i < m; i++) { ctx.fillStyle = P ? RB[i % 6] : (i % 2 ? '#ffc43d' : '#7a1220'); ctx.globalAlpha = P ? .62 : (i % 2 ? .75 : .9); ctx.beginPath(); ctx.moveTo(0, 0); ctx.arc(0, 0, 1200, i / m * Math.PI * 2, (i + 1) / m * Math.PI * 2); ctx.fill(); } ctx.restore(); ctx.globalAlpha = 1;
      const v = ctx.createRadialGradient(cx, cy, 150, cx, cy, 820); v.addColorStop(0, P ? 'rgba(255,255,255,.55)' : 'rgba(255,248,210,.85)'); v.addColorStop(.35, 'rgba(0,0,0,0)'); v.addColorStop(1, 'rgba(5,0,12,.86)'); ctx.fillStyle = v; ctx.fillRect(0, 0, W, H);
      const duo = winners.length > 1, R = (duo ? 190 : 262) * back(k / .55) * (1 + .018 * Math.sin(k * 6));
      winners.forEach((w, j) => {
        const x = duo ? cx + (j ? 235 : -235) : cx;
        if (R > 2) {
          ctx.save(); ctx.shadowColor = P ? '#fff' : '#ffcf4a'; ctx.shadowBlur = 70; ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(x, cy, R + 24, 0, 7); ctx.fill(); ctx.restore();
          for (let i = 0; i < 48; i++) { ctx.beginPath(); ctx.lineWidth = 26; ctx.strokeStyle = P ? RB[Math.floor(i / 8 + k * 5) % 6] : GOLD[Math.floor(i / 5 + k * 7) % 5]; ctx.arc(x, cy, R + 12, i / 48 * Math.PI * 2, (i + 1.15) / 48 * Math.PI * 2); ctx.stroke(); }
          avatar(players[w], x, cy, R);
        }
        const kc = clamp((k - .55) / .4); if (kc > 0) { ctx.save(); ctx.globalAlpha = clamp(kc * 2); ctx.translate(x, lerp(-140, cy - (duo ? 190 : 262) - 34, back(kc))); ctx.rotate(-.1 + .04 * Math.sin(k * 5)); ctx.font = `${duo ? 150 : 200}px "Apple Color Emoji"`; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; ctx.fillText('👑', 0, 0); ctx.restore(); }
      });
      for (const c of conf) { // два залпа и медленное падение
        for (const start of S.salvos) { const q = k - start - c.d * .3; if (q <= 0 || q > 5.5) continue; const dr = 1 - Math.exp(-1.7 * q), x = cx + Math.cos(c.a) * c.v * dr * .75, y = cy + Math.sin(c.a) * c.v * dr * .62 + 95 * q * q * .9; if (y > H + 30) continue; ctx.save(); ctx.globalAlpha = clamp(5.5 - q); ctx.translate(x + 14 * Math.sin(q * 4 + c.w), y); ctx.rotate(c.w + q * 5 * (c.k - .5)); ctx.scale(1, Math.cos(q * 7 + c.w)); ctx.fillStyle = P ? RB[c.c] : GOLD[c.c % 5]; ctx.fillRect(-c.s / 2, -c.s / 3, c.s, c.s * .66); ctx.restore(); }
      }
      const pl = ctx.createLinearGradient(0, 740, 0, H); pl.addColorStop(0, 'rgba(6,0,14,0)'); pl.addColorStop(.35, 'rgba(6,0,14,.62)'); pl.addColorStop(1, 'rgba(6,0,14,.8)'); ctx.fillStyle = pl; ctx.fillRect(-30, 740, W + 60, H - 700);
      const kt = (k - .3) / .28, kn = (k - .85) / .3;
      if (kt > 0) title(duo ? (P ? `НИЧЬЯ! ПИДОРЫ ${year} ГОДА` : `НИЧЬЯ! КРАСАВЧИКИ ${year}`) : (P ? `ПИДОР ${year} ГОДА` : `КРАСАВЧИК ${year} ГОДА`), 858, 116, { s: lerp(2.4, 1, easeOut(kt)), a: clamp(kt * 2), fill: P ? rainbow(-460, 460, k * 6) : gold(-55, 55), glow: P ? '#7a2bff' : '#ff9d00' });
      if (kn > 0) title(winners.map(w => players[w].name).join(' и '), 985, 104, { s: lerp(1.8, 1, easeOut(kn)), a: clamp(kn * 2), fill: '#fff', glow: P ? '#ff2d87' : '#ffb52e' });
      const fl = 1 - clamp(k / .5); if (fl > 0) { ctx.fillStyle = `rgba(255,255,255,${fl})`; ctx.fillRect(0, 0, W, H); }
    }

    function draw(t) {
      ctx.setTransform(1, 0, 0, 1, 0, 0); ctx.globalAlpha = 1; ctx.shadowBlur = 0; ctx.shadowColor = 'transparent';
      if (t >= S.reveal) { const k = t - S.reveal, q = 26 * Math.exp(-6 * k); ctx.translate(q * Math.sin(k * 90), q * Math.cos(k * 77)); return reveal(t); }
      if (t >= S.black) { ctx.fillStyle = '#000'; ctx.fillRect(0, 0, W, H); const k = t - S.black, a = Math.max(0, Math.sin((k - .35) * 5.2)) * clamp((k - .35) * 3); if (k > .35 && k < 1.55) title('И ЭТО…', H / 2, 96, { a: a * .9, fill: P ? '#ff3b5c' : '#ffd45e' }); return; }
      const last = S.elims.reduce((m, e) => e.t <= t && t - e.t < .3 ? e.t : m, -1); if (last > 0) { const q = 12 * (1 - (t - last) / .3); ctx.translate(q * Math.sin(t * 95), q * Math.cos(t * 83)); }
      backdrop(t); intro(t);
      const kh = clamp((t - S.cardsIn - .5) / .4), kf = clamp((t - S.final - .3) / .4);
      if (kh > 0 && kf < 1) title(P ? 'КТО ЖЕ ЭТО?' : 'КТО ВОЗЬМЁТ КОРОНУ?', 105, 92, { a: kh * (1 - kf), fill: P ? '#fff' : gold(-45, 45) });
      if (kf > 0) title('ОСТАЛИСЬ ДВОЕ', 170, 126, { a: kf, s: lerp(1.7, 1, easeOut(kf)) * (1 + .02 * Math.sin(t * 7.5)), fill: P ? '#ff3b5c' : gold(-60, 60), glow: P ? '#ff1f4b' : '#ffb52e' });
      for (let i = 0; i < n; i++) if (!S.finalists.includes(i)) card(i, t); S.finalists.forEach(i => card(i, t));
      if (S.finalists.length > 1 && kf > 0) title('VS', 590, 92, { a: kf, fill: '#fff', glow: '#000' });
      if (!P) curtains((t - 2.7) / 1.1), t < 3.4 && intro(t);
      if (t > S.final) { const k = clamp((t - S.final) / (S.black - S.final)), v = ctx.createRadialGradient(W / 2, H / 2, lerp(700, 330, k), W / 2, H / 2, 860); v.addColorStop(0, 'rgba(0,0,0,0)'); v.addColorStop(1, `rgba(0,0,0,${.9 * k})`); ctx.fillStyle = v; ctx.fillRect(-40, -40, W + 80, H + 80); }
      if (t < .3) { ctx.fillStyle = `rgba(0,0,0,${1 - t / .3})`; ctx.fillRect(0, 0, W, H); }
    }
    return { S, draw };
  }
  root.Ceremony = { schedule, make, rng, W, H };
})(typeof window !== 'undefined' ? window : globalThis);
