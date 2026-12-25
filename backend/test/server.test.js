'use strict';
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createApp } = require('../src/server');
const { validateConfig } = require('../src/schema');
const { buildXrayConfig } = require('../public/xray-builder');

const defaults = () => JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/default-config.json')));
const PASSWORD = 'correct-horse-battery';

const DEPLOY = 'deploy-token-for-tests';

async function withServer(fn) {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'editor-'));
  const { server } = createApp({ dataDir, adminPassword: PASSWORD, deployToken: DEPLOY });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  try { await fn(base); } finally { server.close(); server.closeAllConnections(); fs.rmSync(dataDir, { recursive: true, force: true }); }
}
const login = async (base) => (await (await fetch(`${base}/admin/api/login`, { method: 'POST', body: JSON.stringify({ password: PASSWORD }) })).json()).token;
const auth = (t, extra = {}) => ({ headers: { Authorization: `Bearer ${t}` }, ...extra });

const post = (base, t, p, body = {}) => fetch(`${base}/admin/api/${p}`, auth(t, { method: 'POST', body: JSON.stringify(body) }));

test('конфиг по умолчанию проходит проверку', () => assert.deepStrictEqual(validateConfig(defaults()), []));

test('посты: публикация, проверка и удаление', () => withServer(async (base) => {
  const t = await login(base);
  assert.strictEqual((await fetch(`${base}/admin/api/posts`, { method: 'POST', body: '{}' })).status, 401);
  assert.strictEqual((await post(base, DEPLOY, 'posts', { title: 'А', text: 'Б', news: true })).status, 401);
  assert.strictEqual((await post(base, t, 'posts', { title: '', text: 'Б', news: true })).status, 422);
  assert.strictEqual((await post(base, t, 'posts', { title: 'А', text: 'Б' })).status, 422);
  assert.strictEqual((await post(base, t, 'posts', { title: 'А', text: 'Б', news: true, url: 'javascript:alert(1)' })).status, 422);
  const { post: created } = await (await post(base, t, 'posts', { title: 'Работы', text: 'Сегодня', notify: true, url: 'https://t.me/x' })).json();
  const { items } = await (await fetch(`${base}/v1/posts`)).json();
  assert.deepStrictEqual([items[0].id, items[0].notify, items[0].news], [created.id, true, false]);
  assert.strictEqual((await fetch(`${base}/admin/api/posts/${created.id}`, auth(t, { method: 'DELETE' }))).status, 200);
  assert.strictEqual((await (await fetch(`${base}/v1/posts`)).json()).items.length, 0);
}));

test('проверка фона и регистрации', () => {
  const c = defaults();
  assert.deepStrictEqual(validateConfig(c), []);
  c.brand.backgroundUrl = 'http://bad.example/a.png';
  c.brand.backgroundDim = 99;
  c.login.registration = 'да';
  const paths = validateConfig(c).map((e) => e.path);
  for (const p of ['brand.backgroundUrl', 'brand.backgroundDim', 'login']) assert.ok(paths.includes(p), p);
});

test('проверка источника маршрутизации и User-Agent', () => {
  const c = defaults();
  c.routing.source = 'other';
  c.subscription.userAgent = 'Клиент';
  const paths = validateConfig(c).map((e) => e.path);
  for (const p of ['routing.source', 'subscription.userAgent']) assert.ok(paths.includes(p), p);
});

test('проверка раздела о проекте', () => {
  const c = defaults();
  c.about.siteUrl = 'javascript:alert(1)';
  c.about.offerText = 5;
  const paths = validateConfig(c).map((e) => e.path);
  for (const p of ['about.siteUrl', 'about.offerText']) assert.ok(paths.includes(p), p);
});

test('адрес с пробелами не проходит проверку', () => {
  const c = defaults();
  c.api.cabinetBaseUrl = '   https://panel.example.com/api';
  assert.ok(validateConfig(c).some((e) => e.path === 'api.cabinetBaseUrl'));
});

test('отклоняет короткий пароль администратора', () => assert.throws(() => createApp({ dataDir: os.tmpdir(), adminPassword: 'short' })));

test('проверка ловит опасные и неверные значения', () => {
  const c = defaults();
  c.api.cabinetBaseUrl = 'http://insecure.example.com';
  c.brand.colors.primary = 'red';
  c.screens.homeBlocks = ['status'];
  c.routing.rules[0].values = ['bad value'];
  c.xray.advancedOverlay = { outbounds: [] };
  const paths = validateConfig(c).map((e) => e.path);
  for (const p of ['api.cabinetBaseUrl', 'brand.colors.primary', 'screens.homeBlocks', 'routing.rules.0.values', 'xray.advancedOverlay']) assert.ok(paths.includes(p), p);
});

test('админка закрыта без токена и с поддельным токеном', () => withServer(async (base) => {
  assert.strictEqual((await fetch(`${base}/admin/api/draft`)).status, 401);
  const r = await fetch(`${base}/admin/api/draft`, auth(`${Date.now() + 1e7}.forged`));
  assert.strictEqual(r.status, 401);
  assert.strictEqual((await fetch(`${base}/admin/api/login`, { method: 'POST', body: '{"password":"wrong"}' })).status, 401);
}));

test('вход ограничен по числу попыток', () => withServer(async (base) => {
  let last;
  for (let i = 0; i < 11; i++) last = await fetch(`${base}/admin/api/login`, { method: 'POST', body: '{"password":"wrong"}' });
  assert.strictEqual(last.status, 429);
}));

test('публикация, ETag и откат версии', () => withServer(async (base) => {
  const t = await login(base);
  assert.strictEqual((await fetch(`${base}/v1/config`)).status, 404);
  const draft = (await (await fetch(`${base}/admin/api/draft`, auth(t))).json()).draft;
  draft.brand.appName = 'Первая';
  await fetch(`${base}/admin/api/draft`, auth(t, { method: 'PUT', body: JSON.stringify(draft) }));
  assert.strictEqual((await fetch(`${base}/admin/api/publish`, auth(t, { method: 'POST', body: '{}' }))).status, 200);
  const pub = await fetch(`${base}/v1/config`);
  const etag = pub.headers.get('etag');
  const body = await pub.json();
  assert.strictEqual(body.brand.appName, 'Первая');
  assert.strictEqual(body.version, 1);
  assert.strictEqual((await fetch(`${base}/v1/config`, { headers: { 'If-None-Match': etag } })).status, 304);

  body.brand.appName = 'Вторая';
  await fetch(`${base}/admin/api/draft`, auth(t, { method: 'PUT', body: JSON.stringify(body) }));
  await fetch(`${base}/admin/api/publish`, auth(t, { method: 'POST', body: '{}' }));
  assert.strictEqual((await (await fetch(`${base}/v1/config`)).json()).version, 2);
  const restored = await (await fetch(`${base}/admin/api/versions/1/restore`, auth(t, { method: 'POST' }))).json();
  assert.strictEqual(restored.draft.brand.appName, 'Первая');
}));

test('старый черновик получает новые настройки', () => {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'editor-'));
  const old = defaults();
  delete old.notifications;
  delete old.api.botType;
  old.brand.appName = 'Старый';
  fs.writeFileSync(path.join(dataDir, 'state.json'), JSON.stringify({ draft: old, versions: [], nextVersion: 1 }));
  const { store } = createApp({ dataDir, adminPassword: PASSWORD });
  assert.strictEqual(store.draft.brand.appName, 'Старый');
  assert.strictEqual(store.draft.api.botType, defaults().api.botType);
  assert.deepStrictEqual(validateConfig(store.draft), []);
  fs.rmSync(dataDir, { recursive: true, force: true });
});

test('проверяет настройки бота и уведомлений', () => {
  const c = defaults();
  c.api.botType = 'other';
  c.notifications.daysBefore = [0];
  c.notifications.title = '';
  c.support = { tickets: 'да' };
  const paths = validateConfig(c).map((e) => e.path);
  for (const p of ['api.botType', 'notifications.daysBefore', 'notifications.title', 'support.tickets']) assert.ok(paths.includes(p), p);
});

test('нельзя опубликовать конфиг с ошибками', () => withServer(async (base) => {
  const t = await login(base);
  const c = defaults();
  c.brand.appName = '';
  await fetch(`${base}/admin/api/draft`, auth(t, { method: 'PUT', body: JSON.stringify(c) }));
  assert.strictEqual((await fetch(`${base}/admin/api/publish`, auth(t, { method: 'POST', body: '{}' }))).status, 422);
  assert.strictEqual((await fetch(`${base}/v1/config`)).status, 404);
}));

test('загрузка принимает картинки и отклоняет SVG', () => withServer(async (base) => {
  const t = await login(base);
  const svg = await fetch(`${base}/admin/api/media`, auth(t, { method: 'POST', body: '<svg onload="alert(1)"/>' }));
  assert.strictEqual(svg.status, 415);
  const png = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), Buffer.alloc(16)]);
  const ok = await (await fetch(`${base}/admin/api/media`, auth(t, { method: 'POST', body: png }))).json();
  const media = await fetch(base + ok.url);
  assert.strictEqual(media.status, 200);
  assert.strictEqual(media.headers.get('content-type'), 'image/png');
  assert.strictEqual((await fetch(`${base}/media/..%2f..%2fstate.json`)).status, 404);
}));

const fakeApk = (seed) => Buffer.concat([Buffer.from('PK\x03\x04', 'latin1'), Buffer.from(seed)]);
const upload = (base, token, body, code = 2) => fetch(`${base}/admin/api/releases?versionCode=${code}&versionName=1.0.${code}&coreVersion=v26.1.1`, { method: 'PUT', headers: { Authorization: `Bearer ${token}` }, body });

test('токен сборки загружает APK, но не открывает админку', () => withServer(async (base) => {
  assert.strictEqual((await upload(base, 'wrong', fakeApk('a'))).status, 401);
  assert.strictEqual((await upload(base, DEPLOY, Buffer.from('not an apk at all'))).status, 415);
  const r = await upload(base, DEPLOY, fakeApk('a'));
  assert.strictEqual(r.status, 200);
  assert.strictEqual((await fetch(`${base}/admin/api/draft`, auth(DEPLOY))).status, 401);
  assert.strictEqual((await post(base, DEPLOY, 'releases/2/publish')).status, 401);
  const bad = await fetch(`${base}/admin/api/releases?versionCode=abc&versionName=1`, { method: 'PUT', headers: { Authorization: `Bearer ${DEPLOY}` }, body: fakeApk('b') });
  assert.strictEqual(bad.status, 400);
}));

test('клиенты видят сборку только после публикации', () => withServer(async (base) => {
  const t = await login(base);
  const body = fakeApk('содержимое сборки');
  const { release } = await (await upload(base, DEPLOY, body)).json();
  assert.strictEqual(release.sha256, require('node:crypto').createHash('sha256').update(body).digest('hex'));
  assert.strictEqual((await fetch(`${base}/v1/update`)).status, 404);
  assert.strictEqual((await post(base, t, 'releases/99/publish')).status, 404);
  assert.strictEqual((await post(base, t, 'releases/2/publish', { mandatory: true, notes: 'Новое ядро' })).status, 200);
  const u = await (await fetch(`${base}/v1/update`)).json();
  assert.deepStrictEqual([u.versionCode, u.coreVersion, u.mandatory, u.notes], [2, 'v26.1.1', true, 'Новое ядро']);
  const apk = await fetch(base + u.url);
  assert.strictEqual(apk.headers.get('content-type'), 'application/vnd.android.package-archive');
  assert.ok(Buffer.from(await apk.arrayBuffer()).equals(body));
  const etag = `"${release.sha256}"`;
  for (const url of [base + u.url, base + '/download/android.apk']) {
    const head = await fetch(url, { method: 'HEAD' });
    assert.strictEqual(head.status, 200);
    assert.strictEqual(head.headers.get('content-length'), String(body.length));
    assert.strictEqual(head.headers.get('accept-ranges'), 'bytes');
    assert.strictEqual(head.headers.get('etag'), etag);
    const resumed = await fetch(url, { headers: { Range: 'bytes=2-', 'If-Match': etag } });
    assert.strictEqual(resumed.status, 206);
    assert.strictEqual(resumed.headers.get('content-range'), `bytes 2-${body.length - 1}/${body.length}`);
    assert.deepStrictEqual(Buffer.from(await resumed.arrayBuffer()), body.subarray(2));
    assert.strictEqual((await fetch(url, { headers: { Range: 'bytes=2-', 'If-Match': '"old"' } })).status, 412);
    assert.strictEqual((await fetch(url, { headers: { Range: `bytes=${body.length}-` } })).status, 416);
  }
  assert.strictEqual((await fetch(`${base}/apk/../state.json`)).status, 404);
  assert.strictEqual((await post(base, t, 'releases/unpublish')).status, 200);
  assert.strictEqual((await fetch(`${base}/v1/update`)).status, 404);
}));

test('нельзя опубликовать версию старее текущей', () => withServer(async (base) => {
  const t = await login(base);
  await upload(base, DEPLOY, fakeApk('a'), 2);
  await upload(base, DEPLOY, fakeApk('b'), 3);
  assert.strictEqual((await post(base, t, 'releases/3/publish')).status, 200);
  assert.strictEqual((await post(base, t, 'releases/2/publish')).status, 409);
}));

test('временный откат Android сохраняет текущий Windows и блокирует ссылку APK', () => withServer(async (base) => {
  const t = await login(base);
  const previous = fakeApk('previous');
  const blocked = fakeApk('blocked');
  await upload(base, DEPLOY, previous, 2);
  await upload(base, DEPLOY, blocked, 3);
  const msi = Buffer.concat([Buffer.from('d0cf11e0a1b11ae1', 'hex'), Buffer.from('current Windows')]);
  assert.strictEqual((await fetch(`${base}/admin/api/releases/windows?versionCode=3`, {
    method: 'PUT', headers: { Authorization: `Bearer ${DEPLOY}` }, body: msi,
  })).status, 200);
  assert.strictEqual((await post(base, t, 'releases/3/publish', { mandatory: true, notes: 'current' })).status, 200);
  const current = await (await fetch(`${base}/v1/update`)).json();
  const windows = await (await fetch(`${base}/v1/update?platform=windows`)).json();
  assert.strictEqual((await post(base, t, 'releases/3/publish', { androidVersionCode: 1 })).status, 400);
  assert.strictEqual((await post(base, t, 'releases/3/publish', { androidVersionCode: 2, mandatory: true, notes: 'current' })).status, 200);
  const android = await (await fetch(`${base}/v1/update`)).json();
  assert.strictEqual(android.versionCode, 2);
  assert.strictEqual(android.mandatory, false);
  assert.deepStrictEqual(await (await fetch(`${base}/v1/update?platform=windows`)).json(), windows);
  assert.deepStrictEqual(Buffer.from(await (await fetch(`${base}/download/android.apk`)).arrayBuffer()), previous);
  assert.strictEqual((await fetch(`${base}${current.url}`)).status, 410);
  await upload(base, DEPLOY, fakeApk('next'), 4);
  assert.strictEqual((await post(base, t, 'releases/4/publish', { keepWindows: true, notes: 'next' })).status, 200);
  assert.strictEqual((await (await fetch(`${base}/v1/update`)).json()).versionCode, 4);
  assert.deepStrictEqual(await (await fetch(`${base}/v1/update?platform=windows`)).json(), windows);
  assert.deepStrictEqual(Buffer.from(await (await fetch(`${base}/download/windows.msi`)).arrayBuffer()), msi);
  assert.strictEqual((await fetch(`${base}${current.url}`)).status, 410);
}));

test('старые сборки удаляются, опубликованная остаётся', () => withServer(async (base) => {
  const t = await login(base);
  await upload(base, DEPLOY, fakeApk('first'), 2);
  await post(base, t, 'releases/2/publish');
  for (let c = 3; c <= 9; c++) await upload(base, DEPLOY, fakeApk(`s${c}`), c);
  const { releases } = await (await fetch(`${base}/admin/api/releases`, auth(t))).json();
  assert.deepStrictEqual(releases.map((r) => r.versionCode), [9, 8, 7, 6, 5, 2]);
  const u = await (await fetch(`${base}/v1/update`)).json();
  assert.strictEqual((await fetch(base + u.url)).status, 200);
}));

test('кнопка сборки сообщает, если GitHub не настроен', () => withServer(async (base) => {
  const t = await login(base);
  assert.strictEqual((await post(base, t, 'releases/build')).status, 501);
}));

test('сборка совпадает с эталоном, общим с Kotlin', () => {
  const dir = path.join(__dirname, '../../shared/fixtures');
  const files = fs.readdirSync(dir).filter((f) => f.endsWith('.input.json'));
  assert.ok(files.length >= 2);
  for (const f of files) {
    const { config, outbound } = JSON.parse(fs.readFileSync(path.join(dir, f)));
    const expected = JSON.parse(fs.readFileSync(path.join(dir, f.replace('.input.', '.expected.'))));
    assert.deepStrictEqual(buildXrayConfig(config, outbound), expected, f);
  }
});

test('Установщик Windows публикуется вместе со сборкой', async () => {
  await withServer(async (base) => {
    const msi = Buffer.concat([Buffer.from('d0cf11e0a1b11ae1', 'hex'), Buffer.from('msi-body')]);
    const putMsi = (code, body, token = DEPLOY) => fetch(`${base}/admin/api/releases/windows?versionCode=${code}`, { method: 'PUT', headers: { Authorization: `Bearer ${token}` }, body });
    assert.strictEqual((await fetch(`${base}/download/android.apk`)).status, 404);
    assert.strictEqual((await putMsi(2, msi, 'wrong')).status, 401);
    assert.strictEqual((await putMsi(2, msi)).status, 404);
    assert.strictEqual((await upload(base, DEPLOY, fakeApk('a'))).status, 200);
    assert.strictEqual((await putMsi(2, Buffer.from('not an installer file'))).status, 415);
    const t = await login(base);
    assert.strictEqual((await post(base, t, 'releases/2/publish', { mandatory: true })).status, 200);
    assert.strictEqual((await fetch(`${base}/v1/update?platform=windows`)).status, 404);
    assert.strictEqual((await fetch(`${base}/v1/update`)).status, 200);
    assert.strictEqual((await putMsi(2, msi)).status, 200);
    const update = await (await fetch(`${base}/v1/update?platform=windows`)).json();
    assert.match(update.url, /^\/apk\/[a-f0-9]{64}\.msi$/);
    assert.strictEqual(update.mandatory, true);
    const file = await fetch(base + update.url);
    assert.strictEqual(file.status, 200);
    assert.ok(Buffer.from(await file.arrayBuffer()).equals(msi));
    const directApk = await fetch(`${base}/download/android.apk`);
    assert.strictEqual(directApk.status, 200);
    assert.match(directApk.headers.get('content-disposition'), /attachment; filename="uncleMishaVPN\.apk"/);
    await directApk.arrayBuffer();
    const directMsi = await fetch(`${base}/download/windows.msi`);
    assert.strictEqual(directMsi.status, 200);
    assert.ok(Buffer.from(await directMsi.arrayBuffer()).equals(msi));
    const namedApk = await fetch(`${base}/apk/uncleMishaVPN.apk`);
    assert.strictEqual(namedApk.status, 200);
    assert.match(namedApk.headers.get('content-disposition'), /attachment; filename="uncleMishaVPN\.apk"/);
    await namedApk.arrayBuffer();
    const namedMsi = await fetch(`${base}/apk/uncleMishaVPN.msi`);
    assert.strictEqual(namedMsi.status, 200);
    assert.match(namedMsi.headers.get('content-disposition'), /attachment; filename="uncleMishaVPN\.msi"/);
    assert.ok(Buffer.from(await namedMsi.arrayBuffer()).equals(msi));
    const android = await (await fetch(`${base}/v1/update`)).json();
    assert.match(android.url, /\.apk$/);

    const newMsi = Buffer.concat([msi, Buffer.from('-new')]);
    const independent = '2&windowsVersionCode=3&windowsVersionName=2.0.2&windowsNotes=Tray';
    assert.strictEqual((await putMsi(independent, newMsi)).status, 401);
    assert.strictEqual((await putMsi(independent, newMsi, t)).status, 200);
    const windowsOnly = await (await fetch(`${base}/v1/update?platform=windows`)).json();
    assert.strictEqual(windowsOnly.versionCode, 3);
    assert.strictEqual(windowsOnly.versionName, '2.0.2');
    assert.strictEqual(windowsOnly.notes, 'Tray');
    assert.strictEqual(windowsOnly.mandatory, false);
    assert.deepStrictEqual(await (await fetch(`${base}/v1/update`)).json(), android);
    assert.deepStrictEqual(Buffer.from(await (await fetch(`${base}/download/windows.msi`)).arrayBuffer()), newMsi);
    assert.strictEqual((await putMsi(2, msi)).status, 409);
  });
});
