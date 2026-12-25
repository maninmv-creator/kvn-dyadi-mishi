'use strict';
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { pipeline } = require('node:stream/promises');
const { Store } = require('./store');
const { validateConfig, validatePost } = require('./schema');
const { TelegramNews } = require('./telegram-news');
const { createTvPairing } = require('./tv-pairing');

const PUBLIC_DIR = path.join(__dirname, '..', 'public');
const DEFAULTS_CANDIDATES = [path.join(__dirname, '..', '..', 'shared', 'default-config.json'), path.join(__dirname, '..', 'shared', 'default-config.json')];
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.png': 'image/png', '.jpg': 'image/jpeg', '.webp': 'image/webp', '.ttf': 'font/ttf', '.txt': 'text/plain; charset=utf-8' };
const SESSION_MS = 12 * 3600 * 1000;
const MAX_BODY = 1024 * 1024;
const MAX_IMAGE = 5 * 1024 * 1024;
const MAX_APK = 500 * 1024 * 1024;
const APK_TYPE = 'application/vnd.android.package-archive';

function sha(s) { return crypto.createHash('sha256').update(s).digest(); }

function detectImage(buf) {
  if (buf.length > 8 && buf.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]))) return 'png';
  if (buf.length > 3 && buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff) return 'jpg';
  if (buf.length > 12 && buf.toString('latin1', 0, 4) === 'RIFF' && buf.toString('latin1', 8, 12) === 'WEBP') return 'webp';
  return null;
}

class HttpError extends Error {
  constructor(status, message, details) { super(message); this.status = status; this.details = details; }
}

function createApp({ dataDir, adminPassword, sessionSecret = crypto.randomBytes(32), deployToken = '', github = {}, monitorTelegram = false }) {
  if (!adminPassword || adminPassword.length < 12) throw new Error('ADMIN_PASSWORD должен быть не короче 12 символов');
  const defaultsPath = DEFAULTS_CANDIDATES.find((p) => fs.existsSync(p));
  const store = new Store(dataDir, JSON.parse(fs.readFileSync(defaultsPath, 'utf8')));
  const telegram = new TelegramNews(dataDir, store);
  const attempts = new Map();
  const tvPairing = createTvPairing();

  const sign = (payload) => crypto.createHmac('sha256', sessionSecret).update(payload).digest('base64url');
  const issueToken = () => {
    const payload = String(Date.now() + SESSION_MS);
    return `${payload}.${sign(payload)}`;
  };
  const tokenValid = (token) => {
    const [payload, mac] = String(token || '').split('.');
    if (!payload || !mac) return false;
    const a = Buffer.from(mac);
    const b = Buffer.from(sign(payload));
    return a.length === b.length && crypto.timingSafeEqual(a, b) && Number(payload) > Date.now();
  };

  const readBody = (req, limit) => new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > limit) { reject(new HttpError(413, 'Слишком большой запрос')); req.destroy(); return; }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
  const readJson = async (req) => {
    try { return JSON.parse((await readBody(req, MAX_BODY)).toString('utf8')); }
    catch (e) { if (e instanceof HttpError) throw e; throw new HttpError(400, 'Неверный JSON'); }
  };
  const send = (res, status, body, headers = {}) => {
    const data = Buffer.isBuffer(body) ? body : Buffer.from(JSON.stringify(body));
    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': data.length, ...headers });
    res.end(data);
  };
  const clientIp = (req) => req.socket.remoteAddress || 'unknown';

  function checkLoginRate(ip) {
    const now = Date.now();
    const rec = attempts.get(ip);
    if (!rec || rec.until < now) { attempts.set(ip, { n: 1, until: now + 15 * 60 * 1000 }); return; }
    rec.n += 1;
    if (rec.n > 10) throw new HttpError(429, 'Слишком много попыток входа. Подождите 15 минут.');
  }

  const safeEqual = (a, b) => crypto.timingSafeEqual(sha(a), sha(b));

  /** Сохраняет файл потоком: сборка весит сотни мегабайт и не должна занимать память. */
  async function receiveFile(req, ext, magic, wrongType) {
    const tmp = path.join(store.apkDir, `upload-${crypto.randomUUID()}.tmp`);
    const hash = crypto.createHash('sha256');
    let size = 0;
    let head = Buffer.alloc(0);
    try {
      await pipeline(req, async function* (source) {
        for await (const chunk of source) {
          size += chunk.length;
          if (size > MAX_APK) throw new HttpError(413, 'Файл слишком большой');
          if (head.length < magic.length) head = Buffer.concat([head, chunk.subarray(0, magic.length)]);
          hash.update(chunk);
          yield chunk;
        }
      }, fs.createWriteStream(tmp));
      if (head.length < magic.length || !head.subarray(0, magic.length).equals(magic)) throw new HttpError(415, wrongType);
      const sha256 = hash.digest('hex');
      fs.renameSync(tmp, path.join(store.apkDir, `${sha256}.${ext}`));
      return { sha256, size };
    } finally {
      fs.rmSync(tmp, { force: true });
    }
  }

  async function receiveApk(req, url) {
    const versionCode = Number(url.searchParams.get('versionCode'));
    const versionName = url.searchParams.get('versionName') || '';
    const coreVersion = url.searchParams.get('coreVersion') || '';
    if (!Number.isInteger(versionCode) || versionCode < 1 || versionCode > 2100000000) throw new HttpError(400, 'Неверный versionCode');
    if (!/^[\w.+-]{1,40}$/.test(versionName)) throw new HttpError(400, 'Неверный versionName');
    if (!/^[\w.+-]{0,80}$/.test(coreVersion)) throw new HttpError(400, 'Неверная версия ядра');
    const file = await receiveFile(req, 'apk', Buffer.from('PK\x03\x04', 'latin1'), 'Это не APK');
    const release = { versionCode, versionName, coreVersion, ...file, uploadedAt: new Date().toISOString() };
    store.addRelease(release);
    return release;
  }

  /** Установщик Windows прикрепляется к сборке с тем же номером и публикуется вместе с ней. */
  async function receiveMsi(req, url, isAdmin) {
    const versionCode = Number(url.searchParams.get('versionCode'));
    const release = store.releases.find((r) => r.versionCode === versionCode);
    if (!release) throw new HttpError(404, 'Сборка Android с таким номером не найдена');
    const hasWindowsVersion = url.searchParams.has('windowsVersionCode') || url.searchParams.has('windowsVersionName');
    let windowsVersion;
    if (hasWindowsVersion) {
      if (!isAdmin) throw new HttpError(401, 'Войдите заново');
      const code = Number(url.searchParams.get('windowsVersionCode'));
      const name = url.searchParams.get('windowsVersionName') || '';
      if (!Number.isInteger(code) || code <= versionCode || code > 2100000000 || !/^[\w.+-]{1,40}$/.test(name)) {
        throw new HttpError(400, 'Неверная версия Windows');
      }
      windowsVersion = { versionCode: code, versionName: name, mandatory: false, notes: (url.searchParams.get('windowsNotes') || '').slice(0, 1000) };
    }
    const checkWindowsVersion = () => {
      const current = store.releases.find((r) => r.versionCode === versionCode);
      if (!current) throw new HttpError(404, 'Сборка Android с таким номером не найдена');
      if (windowsVersion && store.publishedUpdate?.versionCode !== versionCode) {
        throw new HttpError(409, 'Опубликованный выпуск изменился');
      }
      if ((windowsVersion?.versionCode ?? versionCode) < (current.windows?.versionCode ?? versionCode)) {
        throw new HttpError(409, 'Версия Windows уже новее');
      }
    };
    checkWindowsVersion();
    const file = await receiveFile(req, 'msi', Buffer.from('d0cf11e0a1b11ae1', 'hex'), 'Это не MSI');
    checkWindowsVersion();
    return store.attachWindows(versionCode, { ...file, ...windowsVersion });
  }

  async function startBuild() {
    if (!github.repo || !github.token) throw new HttpError(501, 'На сервере не настроены GITHUB_REPO и GITHUB_TOKEN');
    const r = await fetch(`https://api.github.com/repos/${github.repo}/actions/workflows/build.yml/dispatches`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${github.token}`, Accept: 'application/vnd.github+json', 'User-Agent': 'vpn-app-editor', 'Content-Type': 'application/json' },
      body: JSON.stringify({ ref: github.ref || 'main' }),
    });
    if (!r.ok) throw new HttpError(502, `GitHub отклонил запрос (${r.status}). Проверьте токен и название репозитория.`);
    return { actionsUrl: `https://github.com/${github.repo}/actions` };
  }

  async function api(req, res, url) {
    const { pathname } = url;
    const method = req.method;

    if (method === 'GET' && pathname === '/health') return send(res, 200, { ok: true });
    if (method === 'POST' && pathname === '/integrations/telegram') {
      if (!telegram.authorized(req.headers['x-telegram-bot-api-secret-token'])) throw new HttpError(403, 'Нет доступа');
      return send(res, 200, telegram.receive(await readJson(req)));
    }

    if (method === 'GET' && pathname === '/v1/config') {
      const cfg = store.published;
      if (!cfg) throw new HttpError(404, 'Конфиг ещё не опубликован');
      const body = Buffer.from(JSON.stringify(cfg));
      const etag = `"${crypto.createHash('sha256').update(body).digest('hex').slice(0, 32)}"`;
      if (req.headers['if-none-match'] === etag) { res.writeHead(304, { ETag: etag }); return res.end(); }
      return send(res, 200, body, { ETag: etag, 'Cache-Control': 'no-cache', 'Access-Control-Allow-Origin': '*' });
    }

    if (pathname.startsWith('/v1/tv/pair/')) {
      let body;
      if (method === 'POST') {
        try { body = JSON.parse((await readBody(req, 8192)).toString('utf8')); }
        catch (error) {
          if (error instanceof HttpError) throw error;
          throw new HttpError(400, 'Неверный JSON');
        }
      }
      const receiver = req.headers.authorization?.match(/^Bearer ([A-Za-z0-9_-]+)$/)?.[1];
      const result = tvPairing(method, pathname.slice('/v1/tv/pair/'.length), body, receiver);
      return send(res, result.status, result.body, { 'Cache-Control': 'no-store' });
    }

    if (method === 'GET' && pathname === '/v1/posts') {
      return send(res, 200, { items: store.posts }, {
        'Cache-Control': 'no-cache',
        'Access-Control-Allow-Origin': 'https://unclemisha.ru',
      });
    }

    if (method === 'GET' && pathname === '/v1/update') {
      const pub = store.publishedUpdate;
      const windows = url.searchParams.get('platform') === 'windows';
      const code = windows ? pub?.windowsRelease?.versionCode ?? pub?.versionCode : pub?.androidVersionCode ?? pub?.versionCode;
      const release = store.releases.find((r) => r.versionCode === code);
      if (!release) throw new HttpError(404, 'Обновлений нет');
      const file = windows ? release.windows : release;
      if (!file) throw new HttpError(404, 'Обновлений нет');
      return send(res, 200, {
        versionCode: file.versionCode ?? release.versionCode, versionName: file.versionName ?? release.versionName, coreVersion: windows ? release.coreVersion : file.coreVersion,
        sha256: file.sha256, size: file.size, url: `/apk/${file.sha256}.${windows ? 'msi' : 'apk'}`,
        mandatory: windows ? file.mandatory ?? pub.windowsRelease?.mandatory ?? pub.mandatory : pub.mandatory && pub.androidVersionCode === undefined,
        notes: windows ? file.notes ?? pub.windowsRelease?.notes ?? pub.notes : pub.androidVersionCode === undefined ? pub.notes : '',
      }, { 'Cache-Control': 'no-cache' });
    }

    // Сборка отправляет APK отдельным токеном: он не даёт доступа к остальной админке.
    if (method === 'PUT' && pathname === '/admin/api/releases/windows') {
      const auth = req.headers.authorization || '';
      const bearer = auth.startsWith('Bearer ') ? auth.slice(7) : '';
      const isAdmin = tokenValid(bearer);
      if (!isAdmin && !(deployToken && safeEqual(bearer, deployToken))) throw new HttpError(401, 'Войдите заново');
      return send(res, 200, { release: await receiveMsi(req, url, isAdmin) });
    }

    if (method === 'PUT' && pathname === '/admin/api/releases') {
      const auth = req.headers.authorization || '';
      const bearer = auth.startsWith('Bearer ') ? auth.slice(7) : '';
      if (!tokenValid(bearer) && !(deployToken && safeEqual(bearer, deployToken))) throw new HttpError(401, 'Войдите заново');
      return send(res, 200, { release: await receiveApk(req, url) });
    }

    if (method === 'POST' && pathname === '/admin/api/login') {
      const ip = clientIp(req);
      checkLoginRate(ip);
      const { password } = await readJson(req);
      if (typeof password !== 'string' || !crypto.timingSafeEqual(sha(password), sha(adminPassword))) throw new HttpError(401, 'Неверный пароль');
      attempts.delete(ip);
      return send(res, 200, { token: issueToken() });
    }

    if (pathname.startsWith('/admin/api/')) {
      const auth = req.headers.authorization || '';
      if (!auth.startsWith('Bearer ') || !tokenValid(auth.slice(7))) throw new HttpError(401, 'Войдите заново');
      const route = pathname.slice('/admin/api/'.length);
      if (method === 'GET' && route === 'integrations/telegram') return send(res, 200, await telegram.checkDelivery());
      if (method === 'POST' && route === 'integrations/telegram') {
        const { token } = await readJson(req);
        try { return send(res, 200, await telegram.connect(token)); }
        catch (error) { throw new HttpError(422, error.message); }
      }

      if (method === 'GET' && route === 'draft') return send(res, 200, { draft: store.draft, errors: validateConfig(store.draft), publishedVersion: store.published ? store.published.version : null });
      if (method === 'PUT' && route === 'draft') {
        const config = await readJson(req);
        if (config === null || typeof config !== 'object' || Array.isArray(config)) throw new HttpError(400, 'Конфиг должен быть объектом');
        store.setDraft(config);
        return send(res, 200, { errors: validateConfig(config) });
      }
      if (method === 'POST' && route === 'publish') {
        const { note = '' } = await readJson(req);
        const errors = validateConfig(store.draft);
        if (errors.length) throw new HttpError(422, 'В конфиге есть ошибки', errors);
        return send(res, 200, { config: store.publish(store.draft, String(note).slice(0, 200)) });
      }
      if (method === 'GET' && route === 'versions') return send(res, 200, { versions: store.listVersions() });
      const m = route.match(/^versions\/(\d+)\/restore$/);
      if (method === 'POST' && m) {
        const cfg = store.getVersion(Number(m[1]));
        if (!cfg) throw new HttpError(404, 'Версия не найдена');
        store.setDraft(structuredClone(cfg));
        return send(res, 200, { draft: store.draft });
      }
      if (method === 'GET' && route === 'posts') return send(res, 200, { posts: store.posts });
      if (method === 'POST' && route === 'posts') {
        const body = await readJson(req);
        const error = validatePost(body);
        if (error) throw new HttpError(422, error);
        return send(res, 200, { post: store.addPost(body) });
      }
      const postMatch = route.match(/^posts\/(\d+)$/);
      if (method === 'DELETE' && postMatch) {
        if (!store.deletePost(Number(postMatch[1]))) throw new HttpError(404, 'Запись не найдена');
        return send(res, 200, { ok: true });
      }
      if (method === 'GET' && route === 'releases') {
        return send(res, 200, { releases: store.releases, published: store.publishedUpdate, buildConfigured: Boolean(github.repo && github.token) });
      }
      if (method === 'POST' && route === 'releases/build') return send(res, 200, await startBuild());
      if (method === 'POST' && route === 'releases/unpublish') {
        store.publishUpdate(null);
        return send(res, 200, { published: null });
      }
      const pubMatch = route.match(/^releases\/(\d+)\/publish$/);
      if (method === 'POST' && pubMatch) {
        const versionCode = Number(pubMatch[1]);
        if (!store.releases.some((r) => r.versionCode === versionCode)) throw new HttpError(404, 'Сборка не найдена');
        const current = store.publishedUpdate;
        if (current && versionCode < current.versionCode) throw new HttpError(409, 'Android не умеет откатывать версии: опубликуйте более новую сборку');
        const { mandatory = false, notes = '', androidVersionCode, keepWindows = false } = await readJson(req);
        if (androidVersionCode !== undefined &&
            (!Number.isInteger(androidVersionCode) || androidVersionCode >= versionCode ||
              !store.releases.some((r) => r.versionCode === androidVersionCode))) {
          throw new HttpError(400, 'Резервная версия Android не найдена');
        }
        const android = store.releases.find((r) => r.versionCode === (androidVersionCode ?? versionCode));
        if (store.isWithdrawnApk(`${android.sha256}.apk`)) throw new HttpError(409, 'Сборка Android снята с выдачи');
        const update = { versionCode, mandatory: mandatory === true, notes: String(notes).slice(0, 1000), publishedAt: new Date().toISOString() };
        if (keepWindows === true && current) {
          update.windowsRelease = current.windowsRelease ?? { versionCode: current.versionCode, mandatory: current.mandatory, notes: current.notes };
        }
        if (androidVersionCode !== undefined) update.androidVersionCode = androidVersionCode;
        store.publishUpdate(update);
        return send(res, 200, { published: update });
      }
      if (method === 'POST' && route === 'media') {
        const buf = await readBody(req, MAX_IMAGE);
        const ext = detectImage(buf);
        if (!ext) throw new HttpError(415, 'Поддерживаются PNG, JPG и WebP');
        return send(res, 200, { url: `/media/${store.saveMedia(buf, ext)}` });
      }
      throw new HttpError(404, 'Не найдено');
    }
    return false;
  }

  function serveFile(res, file, cache) {
    fs.readFile(file, (err, data) => {
      if (err) return send(res, 404, { error: 'Не найдено' });
      res.writeHead(200, {
        'Content-Type': MIME[path.extname(file)] || 'application/octet-stream',
        'X-Content-Type-Options': 'nosniff',
        'X-Frame-Options': 'DENY',
        'Referrer-Policy': 'no-referrer',
        'Content-Security-Policy': "default-src 'self'; img-src 'self' https: data: blob:; style-src 'self'; script-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
        'Cache-Control': cache,
      });
      res.end(data);
    });
  }

  function serveInstaller(req, res, file, extension, hash, cache, attachment = false) {
    const size = fs.statSync(file).size;
    const etag = `"${hash}"`;
    const headers = {
      'Content-Type': extension === 'msi' ? 'application/x-msi' : APK_TYPE,
      'X-Content-Type-Options': 'nosniff',
      'Cache-Control': cache,
      'Accept-Ranges': 'bytes',
      ETag: etag,
    };
    if (attachment) headers['Content-Disposition'] = `attachment; filename="uncleMishaVPN.${extension}"`;
    if (req.headers['if-match'] && req.headers['if-match'] !== '*' &&
        !req.headers['if-match'].split(',').some((tag) => tag.trim() === etag)) {
      res.writeHead(412, headers);
      return res.end();
    }
    const range = req.method === 'GET' && (!req.headers['if-range'] || req.headers['if-range'] === etag)
      ? req.headers.range : undefined;
    let start = 0;
    let end = size - 1;
    if (range) {
      const match = /^bytes=(\d*)-(\d*)$/.exec(range);
      if (match && (match[1] || match[2])) {
        start = match[1] ? Number(match[1]) : Math.max(0, size - Number(match[2]));
        if (match[1] && match[2]) end = Math.min(end, Number(match[2]));
      }
      if (!match || (!match[1] && !match[2]) || !Number.isSafeInteger(start) || start > end) {
        res.writeHead(416, { ...headers, 'Content-Range': `bytes */${size}`, 'Content-Length': 0 });
        return res.end();
      }
      headers['Content-Range'] = `bytes ${start}-${end}/${size}`;
    }
    headers['Content-Length'] = end - start + 1;
    res.writeHead(range ? 206 : 200, headers);
    if (req.method === 'HEAD' || size === 0) return res.end();
    return pipeline(fs.createReadStream(file, { start, end }), res).catch(() => res.destroy());
  }

  const server = http.createServer(async (req, res) => {
    try {
      const url = new URL(req.url, 'http://localhost');
      if ((await api(req, res, url)) !== false) return;
      if (req.method !== 'GET' && req.method !== 'HEAD') throw new HttpError(404, 'Не найдено');
      const media = url.pathname.match(/^\/media\/([a-f0-9]+\.(?:png|jpg|webp))$/);
      if (media && req.method === 'GET') return serveFile(res, path.join(store.mediaDir, media[1]), 'public, max-age=31536000, immutable');
      // Постоянные ссылки: всегда отдают опубликованную версию, их можно размещать на сайте и в боте.
      const download = { '/download/android.apk': 'apk', '/download/windows.msi': 'msi', '/apk/uncleMishaVPN.apk': 'apk', '/apk/uncleMishaVPN.msi': 'msi' }[url.pathname];
      if (download) {
        const pub = store.publishedUpdate;
        const code = download === 'apk' ? pub?.androidVersionCode ?? pub?.versionCode : pub?.windowsRelease?.versionCode ?? pub?.versionCode;
        const release = store.releases.find((r) => r.versionCode === code);
        const stored = release && (download === 'msi' ? release.windows : release);
        const file = stored && path.join(store.apkDir, `${stored.sha256}.${download}`);
        if (!file || !fs.existsSync(file)) throw new HttpError(404, 'Опубликованного файла пока нет');
        return serveInstaller(req, res, file, download, stored.sha256, 'no-cache', true);
      }
      const apk = url.pathname.match(/^\/apk\/([a-f0-9]{64}\.(?:apk|msi))$/);
      if (apk) {
        const pub = store.publishedUpdate;
        if (store.isWithdrawnApk(apk[1]) || (pub?.androidVersionCode !== undefined &&
            store.releases.some((r) => r.versionCode === pub.versionCode && apk[1] === `${r.sha256}.apk`))) {
          return send(res, 410, { error: 'Обновление Android временно снято' }, { 'Cache-Control': 'no-store' });
        }
        const file = path.join(store.apkDir, apk[1]);
        if (!fs.existsSync(file)) throw new HttpError(404, 'Не найдено');
        return serveInstaller(req, res, file, path.extname(file).slice(1), apk[1].slice(0, 64), 'public, max-age=31536000, immutable');
      }
      const pub = { '/': 'index.html', '/editor.js': 'editor.js', '/editor.css': 'editor.css', '/xray-builder.js': 'xray-builder.js', '/brand-logo.png': 'brand-logo.png', '/onest.ttf': 'onest.ttf', '/Onest-OFL.txt': 'Onest-OFL.txt' }[url.pathname];
      if (pub && req.method === 'GET') return serveFile(res, path.join(PUBLIC_DIR, pub), 'no-cache');
      throw new HttpError(404, 'Не найдено');
    } catch (e) {
      if (res.headersSent) return res.destroy();
      if (e instanceof HttpError) return send(res, e.status, { error: e.message, details: e.details });
      console.error(e);
      send(res, 500, { error: 'Внутренняя ошибка' });
    }
  });
  if (monitorTelegram) {
    const check = () => { void telegram.checkDelivery(true); };
    server.on('listening', check);
    const timer = setInterval(check, 5 * 60 * 1000); timer.unref();
    server.on('close', () => clearInterval(timer));
  }
  // Большие сборки загружаются дольше стандартного лимита Node.js в 5 минут.
  server.requestTimeout = 60 * 60 * 1000;
  return { server, store };
}

if (require.main === module) {
  const { server } = createApp({
    dataDir: process.env.DATA_DIR || path.join(__dirname, '..', 'data'),
    adminPassword: process.env.ADMIN_PASSWORD,
    sessionSecret: process.env.SESSION_SECRET || undefined,
    deployToken: process.env.DEPLOY_TOKEN || '',
    monitorTelegram: true,
    github: { repo: process.env.GITHUB_REPO, token: process.env.GITHUB_TOKEN, ref: process.env.GITHUB_BRANCH },
  });
  const port = Number(process.env.PORT || 8088);
  server.listen(port, () => console.log(`Редактор запущен на порту ${port}`));
}

module.exports = { createApp };
