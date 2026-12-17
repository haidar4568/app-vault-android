// Renders all JC App Store brand assets from SVG sources with headless Chromium.
// Usage: node generate.js <repoRoot>
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path');
const root = process.argv[2];
const mark = fs.readFileSync(path.join(__dirname, 'mark.svg'), 'utf8');
const defs = mark.match(/<defs>[\s\S]*<\/defs>/)[0];
const letters = s => `<g transform="translate(256 256) scale(${s}) translate(-256 -256)"><g fill="none" stroke="url(#g)" stroke-width="42" stroke-linecap="round" transform="translate(30 0)"><path d="M150 166 V306 A36 36 0 0 1 78 306"/><path d="M369.5 197.6 A92 92 0 1 0 369.5 314.4"/></g></g>`;
const svg = (body, w = 512, h = 512) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}">${defs}${body}</svg>`;
const round = svg(`<circle cx="256" cy="256" r="248" fill="url(#bg)"/><circle cx="256" cy="256" r="232" fill="none" stroke="url(#rim)" stroke-width="5"/>${letters(0.84)}`);
const fg = svg(letters(0.72));
const bg = svg(`<rect width="512" height="512" fill="url(#bg)"/>`);
const mono = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">${letters(0.72).replace('url(#g)', '#fff')}</svg>`;
const banner = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 360">
  <defs>
    <radialGradient id="bb" cx="170" cy="80" r="640" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#27231b"/><stop offset=".5" stop-color="#121113"/><stop offset="1" stop-color="#060607"/></radialGradient>
    <linearGradient id="dv" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#d9b45f" stop-opacity="0"/><stop offset=".5" stop-color="#e6c477"/><stop offset="1" stop-color="#d9b45f" stop-opacity="0"/></linearGradient>
    ${defs.replace(/<\/?defs>/g, '')}
  </defs>
  <rect width="640" height="360" fill="url(#bb)"/>
  <rect x="12" y="12" width="616" height="336" rx="24" fill="none" stroke="#d9b45f" stroke-opacity=".3" stroke-width="2"/>
  <svg x="22" y="60" width="240" height="240" viewBox="0 0 512 512">${letters(1)}</svg>
  <rect x="270" y="112" width="2.5" height="136" fill="url(#dv)"/>
  <text x="302" y="196" font-family="Montserrat" font-weight="600" font-size="46" fill="#f4ead2" letter-spacing="7">APP</text>
  <text x="302" y="248" font-family="Montserrat" font-weight="600" font-size="46" fill="#f4ead2" letter-spacing="7">STORE</text>
</svg>`;

const out = [];
const res = p => path.join(root, 'app/src/main/res', p);
const web = p => path.join(root, 'web/assets', p);
const dens = { mdpi: 1, hdpi: 1.5, xhdpi: 2, xxhdpi: 3, xxxhdpi: 4 };
for (const [d, k] of Object.entries(dens)) {
  out.push([mark, res(`mipmap-${d}/ic_launcher.png`), 48 * k, 48 * k]);
  out.push([round, res(`mipmap-${d}/ic_launcher_round.png`), 48 * k, 48 * k]);
  out.push([fg, res(`mipmap-${d}/ic_launcher_foreground.png`), 108 * k, 108 * k]);
  out.push([bg, res(`mipmap-${d}/ic_launcher_background.png`), 108 * k, 108 * k]);
}
out.push([mono, res('drawable-xxxhdpi/ic_launcher_monochrome.png'), 432, 432]);
out.push([banner, res('drawable-xhdpi/banner.png'), 640, 360]);
out.push([mark, res('drawable-nodpi/logo_mark.png'), 192, 192]);
out.push([mark, res('drawable-nodpi/splash_logo.png'), 384, 384]);
out.push([mark, web('icon-192.png'), 192, 192]);
out.push([mark, web('icon-512.png'), 512, 512]);
out.push([mark, web('icon-180.png'), 180, 180]);
out.push([mark, path.join(root, 'branding/jc-app-store-logo-1024.png'), 1024, 1024]);
out.push([fg, path.join(root, 'branding/jc-app-store-mark-transparent-1024.png'), 1024, 1024]);
out.push([banner, path.join(root, 'branding/jc-app-store-tv-banner-1280x720.png'), 1280, 720]);

(async () => {
  const b = await chromium.launch();
  const p = await b.newPage({ deviceScaleFactor: 1 });
  for (const [src, file, w, h] of out) {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    await p.setViewportSize({ width: Math.round(w), height: Math.round(h) });
    const sized = src.replace(/<svg ([^>]*)>/, (m, a) => `<svg ${a.replace(/\s(width|height)="[^"]*"/g, '')} width="${Math.round(w)}" height="${Math.round(h)}" style="display:block">`);
    await p.setContent(`<html><body style="margin:0;background:transparent">${sized}</body></html>`);
    await p.evaluate(() => document.fonts.ready);
    await p.screenshot({ path: file, omitBackground: true, clip: { x: 0, y: 0, width: Math.round(w), height: Math.round(h) } });
  }
  fs.writeFileSync(web('logo-mark.svg'), mark);
  fs.writeFileSync(web('favicon.svg'), mark);
  fs.writeFileSync(path.join(root, 'branding/jc-app-store-tv-banner.svg'), banner);
  await b.close();
  console.log('rendered', out.length, 'assets');
})();
