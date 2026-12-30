// Ролики церемонии года: по одному на каждого возможного победителя (и пару при ничьей).
//   node render.mjs players.json out/ 2026 [фильтр]     — готовые mp4: <theme>_<id>[_<id>].mp4
//   node render.mjs players.json out/ 2026 фильтр --shots 1.5,8,20  — только кадры для проверки
// MUSIC=файл.mp3 — музыка под победителя вместо встроенных фанфар (сцена растянется под её длину).
// MUSIC_AT=секунды — начать музыку с этого места ролика, а не с выхода победителя.
// players.json: [{"id":1,"name":"Имя","photo":"путь.jpg"}]; photo необязателен. Нужны ffmpeg и playwright.
import { spawn, execFileSync } from 'node:child_process';
import fs from 'node:fs'; import path from 'node:path'; import { createRequire } from 'node:module'; import { fileURLToPath } from 'node:url';
const here = path.dirname(fileURLToPath(import.meta.url)); await import('./scene.js');
const { chromium } = createRequire(import.meta.url)(process.env.PLAYWRIGHT || 'playwright');
const [pf, out, year, filter = ''] = process.argv.slice(2), si = process.argv.indexOf('--shots');
const shots = si > 0 ? process.argv[si + 1].split(',').map(Number) : null, FPS = 30, SR = 44100, JOBS = +(process.env.JOBS || 6);
const MUSIC = process.env.MUSIC, MUSIC_AT = process.env.MUSIC_AT, onReveal = MUSIC && !MUSIC_AT;
const musicLen = MUSIC ? +execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', MUSIC]) : 0, TAIL = onReveal ? Math.max(8, musicLen + .2) : 8;
const players = JSON.parse(fs.readFileSync(pf)).sort((a, b) => a.id - b.id); fs.mkdirSync(out, { recursive: true });

function audio(S, P, file) {
  const N = Math.ceil(S.end * SR), b = new Float32Array(N), r = globalThis.Ceremony.rng('snd');
  const add = (t0, dur, f) => { const s = Math.floor(t0 * SR), m = Math.min(N, s + Math.floor(dur * SR)); for (let i = Math.max(0, s); i < m; i++) b[i] += f((i - s) / SR); };
  const thump = (t, f, v, d = .35) => add(t, d * 2, x => v * Math.sin(2 * Math.PI * (f * x + 26 * (1 - Math.exp(-x * 28)) / 28)) * Math.exp(-x / d * 3.2));
  const noise = (t, d, v, lp, env) => { let y = 0; add(t, d, x => { y += lp * ((r() * 2 - 1) - y); return v * y * env(x / d); }); };
  const brass = (t, d, f, v) => { let y = 0; add(t, d, x => { let s = 0; for (const e of [.997, 1, 1.004]) s += 2 * ((f * e * x) % 1) - 1; const env = Math.min(1, x / .03) * Math.min(1, (d - x) / .25); y += (.07 + .16 * Math.min(1, x / .09)) * (s / 3 - y); return v * y * env; }); };
  add(0, S.black, x => { const k = x / S.black; return (.07 + .1 * k) * (Math.sin(2 * Math.PI * 55 * x) + .6 * Math.sin(2 * Math.PI * 82.4 * x + Math.sin(x * 1.3)) + .35 * k * Math.sin(2 * Math.PI * 116.5 * x)) * Math.min(1, x / .5) * (.8 + .2 * Math.sin(x * 4)); });
  if (P) { let ph = 0; add(.1, 3.2, x => { ph += 2 * Math.PI * (720 + 230 * Math.sin(2 * Math.PI * .85 * x)) / SR; return .1 * Math.sin(ph) * Math.min(1, x / .2) * Math.min(1, (3.2 - x) / .7); }); }
  else [[.15, 392], [.35, 392], [.55, 392], [.72, 523.25], [1.25, 659.25], [1.8, 783.99]].forEach(([t, f], i) => { brass(t, i > 2 ? .6 : .2, f, .26); brass(t, i > 2 ? .6 : .2, f / 2, .18); });
  [.15, .7, 1.25].forEach(t => thump(t, 60, .5));
  for (let i = 0; i < S.n; i++) noise(S.cardsIn + i * .13, .35, .5, .25, k => Math.sin(Math.PI * k) ** 2);
  for (const h of S.hops) { const f = h.fin ? 880 : 1500; add(h.t, .09, x => .28 * Math.sin(2 * Math.PI * f * x) * Math.exp(-x * 60)); }
  for (const e of S.elims) { thump(e.t, 70, .75); noise(e.t, .22, .8, .5, k => (1 - k) ** 3); }
  for (let t = S.final; t < S.black - .2; t += .84) { thump(t, 48, .8, .22); thump(t + .25, 42, .6, .22); }
  const dl = S.black - S.final; let y = 0; add(S.final, dl, x => { y += .35 * ((r() * 2 - 1) - y); const k = x / dl; return (.05 + .5 * k * k) * y * (.45 + .55 * Math.exp(-((x * 21) % 1) * 4)); });
  add(S.final, dl, x => { const k = x / dl; return .11 * k * k * Math.sin(2 * Math.PI * (220 * x + 110 * x * x / dl)); });
  thump(S.black + .45, 46, .75, .22); thump(S.black + .7, 40, .55, .22);
  const R = S.reveal; thump(R, 42, 1.1, .9); noise(R, 2.6, .85, .8, k => (1 - k) ** 4); if (!onReveal) noise(R + 2.6, 1.4, .4, .7, k => (1 - k) ** 4);
  if (!onReveal) [[0, .26, [261.63, 329.63, 392]], [.3, .16, [261.63, 329.63, 392]], [.48, .16, [261.63, 329.63, 392]], [.66, .7, [349.23, 440, 523.25]], [1.42, .34, [392, 493.88, 587.33]], [1.8, .34, [440, 523.25, 659.25]], [2.18, 2.3, [523.25, 659.25, 783.99]], [4.6, .22, [392, 493.88, 587.33]], [4.86, .22, [392, 493.88, 587.33]], [5.12, 2.6, [523.25, 659.25, 1046.5]]].forEach(([t, d, c]) => { c.forEach(f => brass(R + .12 + t, d, f, .3)); brass(R + .12 + t, d, c[0] / 2, .34); thump(R + .12 + t, 55, .4, .25); });
  const pcm = Buffer.alloc(44 + N * 2); pcm.write('RIFF', 0); pcm.writeUInt32LE(36 + N * 2, 4); pcm.write('WAVEfmt ', 8); pcm.writeUInt32LE(16, 16); pcm.writeUInt16LE(1, 20); pcm.writeUInt16LE(1, 22); pcm.writeUInt32LE(SR, 24); pcm.writeUInt32LE(SR * 2, 28); pcm.writeUInt16LE(2, 32); pcm.writeUInt16LE(16, 34); pcm.write('data', 36); pcm.writeUInt32LE(N * 2, 40);
  for (let i = 0; i < N; i++) { const fade = Math.min(1, (N - i) / (SR * .8)); pcm.writeInt16LE(Math.round(Math.tanh(b[i] * 1.15 * fade) * 31000), 44 + i * 2); } fs.writeFileSync(file, pcm);
}

const jobs = []; for (const theme of ['pidor', 'hero']) { players.forEach((_, i) => { jobs.push([theme, [i]]); }); players.forEach((_, i) => { for (let j = i + 1; j < players.length; j++) jobs.push([theme, [i, j]]); }); }
const todo = jobs.map(([theme, w]) => ({ theme, w, name: [theme, ...w.map(i => players[i].id)].join('_') })).filter(j => !filter || new RegExp(filter).test(j.name));
const data = players.map((p, i) => ({ name: p.name, hue: (i * 61 + 200) % 360, src: p.photo ? 'data:image/jpeg;base64,' + fs.readFileSync(path.resolve(path.dirname(pf), p.photo)).toString('base64') : null }));
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM || undefined }), t0 = Date.now();
async function worker() {
  const page = await browser.newPage(); await page.setContent('<canvas id=c width=1080 height=1080></canvas>'); await page.addScriptTag({ path: path.join(here, 'scene.js') });
  await page.evaluate(async d => { for (const p of d) if (p.src) { p.img = new Image(); p.img.src = p.src; await p.img.decode(); const g = p.gray = document.createElement('canvas'); g.width = g.height = 512; const c = g.getContext('2d'); c.filter = 'grayscale(1)'; c.drawImage(p.img, 0, 0, 512, 512); } window.pl = d; }, data);
  for (let j; (j = todo.shift());) {
    const S = await page.evaluate(o => { window.sc = Ceremony.make(document.getElementById('c').getContext('2d', { willReadFrequently: true }), { ...o, players: window.pl }); return sc.S; }, { theme: j.theme, winners: j.w, year: +year, seed: j.name + year, tail: TAIL });
    const grab = ts => page.evaluate(async ts => { const c = document.getElementById('c'), o = []; for (const t of ts) { sc.draw(t); o.push(c.toDataURL('image/jpeg', .93).slice(23)); } return o; }, ts);
    if (shots) { const f = await grab(shots.map(s => s < 0 ? S.reveal - s : s)); f.forEach((x, i) => fs.writeFileSync(path.join(out, `${j.name}_${i}.jpg`), Buffer.from(x, 'base64'))); console.log(j.name, JSON.stringify({ final: S.final, black: S.black, reveal: S.reveal, end: S.end })); continue; }
    const wav = path.join(out, j.name + '.wav'), mp4 = path.join(out, j.name + '.mp4'); audio(S, j.theme === 'pidor', wav);
    const ff = spawn('ffmpeg', ['-y', '-loglevel', 'error', '-f', 'image2pipe', '-c:v', 'mjpeg', '-r', String(FPS), '-i', '-', '-i', wav, ...(MUSIC ? ['-i', MUSIC, '-filter_complex', `[2:a]aresample=${SR},volume=1.5,adelay=${Math.round((onReveal ? S.reveal : +MUSIC_AT) * 1000)}:all=1[m];[1:a][m]amix=inputs=2:duration=first:normalize=0,alimiter=limit=0.95[a]`, '-map', '0:v', '-map', '[a]'] : []), '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '23', '-pix_fmt', 'yuv420p', '-threads', '2', '-c:a', 'aac', '-b:a', '128k', '-movflags', '+faststart', '-shortest', mp4], { stdio: ['pipe', 'inherit', 'inherit'] });
    const n = Math.floor(S.end * FPS); for (let i = 0; i < n; i += 15) { const f = await grab([...Array(Math.min(15, n - i)).keys()].map(q => (i + q) / FPS)); for (const x of f) if (!ff.stdin.write(Buffer.from(x, 'base64'))) await new Promise(r => ff.stdin.once('drain', r)); }
    ff.stdin.end(); const code = await new Promise(r => ff.on('close', r)); fs.unlinkSync(wav); console.log(code ? 'ОШИБКА' : 'ok', j.name, S.end.toFixed(1) + 'с', ((Date.now() - t0) / 1000).toFixed(0) + 'с от старта');
  }
}
await Promise.all([...Array(Math.min(JOBS, todo.length))].map(worker)); await browser.close();
