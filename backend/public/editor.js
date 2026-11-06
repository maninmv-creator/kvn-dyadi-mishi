'use strict';
const $ = (s) => document.querySelector(s);
const BLOCK_NAMES = { status: 'Статус подключения', connect: 'Кнопка подключения', server: 'Выбор сервера', traffic: 'Трафик', expiry: 'Срок подписки', buy: 'Кнопка покупки', support: 'Поддержка' };
const COLOR_NAMES = { primary: 'Основной', accent: 'Второй цвет градиента', onPrimary: 'Текст на основном', background: 'Фон', surface: 'Карточки', text: 'Текст', muted: 'Второстепенный текст', success: 'Подключено', danger: 'Ошибка' };
const TEXT_NAMES = { connect: 'Кнопка: подключить', disconnect: 'Кнопка: отключить', connecting: 'Идёт подключение', connected: 'Статус: подключено', disconnected: 'Статус: отключено', loginTitle: 'Заголовок входа', buy: 'Кнопка покупки', support: 'Ссылка поддержки' };
const RULE_TYPES = { domain: 'Домены', geosite: 'Набор сайтов (geosite)', ip: 'IP или подсеть', geoip: 'Страна по IP (geoip)', port: 'Порт', protocol: 'Протокол' };
const ACTIONS = { proxy: 'Через VPN', direct: 'Напрямую', block: 'Блокировать' };
const PRESETS = [
  { name: 'Сайты России напрямую', type: 'geosite', values: ['category-ru'], action: 'direct' },
  { name: 'IP России напрямую', type: 'geoip', values: ['ru'], action: 'direct' },
  { name: 'Блокировать рекламу', type: 'geosite', values: ['category-ads-all'], action: 'block' },
  { name: 'Блокировать торренты', type: 'protocol', values: ['bittorrent'], action: 'block' },
];
const RU_APPS = [
  'ru.oneme.app', 'ru.ozon.app.android', 'com.wildberries.ru', 'ru.rostel', 'ru.sberbankmobile', 'com.idamob.tinkoff.android',
  'ru.vtb24.mobilebanking.android', 'ru.alfabank.mobile.android', 'ru.yandex.searchplugin', 'ru.yandex.taxi', 'ru.yandex.yandexmaps',
  'ru.yandex.market', 'com.vkontakte.android', 'ru.vk.store', 'com.avito.android', 'ru.mail.mailapp', 'ru.dublgis.dgismobile', 'ru.rutube.app',
];
const SAMPLE_OUTBOUND = {
  protocol: 'vless',
  settings: { vnext: [{ address: 'node.example.com', port: 443, users: [{ id: '00000000-0000-4000-8000-000000000000', encryption: 'none', flow: 'xtls-rprx-vision' }] }] },
  streamSettings: { network: 'tcp', security: 'reality', realitySettings: { serverName: 'example.com', fingerprint: 'chrome', publicKey: 'Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw', shortId: 'abcd' } },
};

let token = sessionStorage.getItem('editor-token') || '';
let cfg = null;
let tab = 'brand';
let saveTimer = null;
let dirty = false;

async function api(path, options = {}) {
  const res = await fetch(path, { ...options, headers: { ...(options.headers || {}), Authorization: `Bearer ${token}` } });
  const data = await res.json().catch(() => ({}));
  if (res.status === 401 && path !== '/admin/api/login') { logout(); throw new Error('Войдите заново'); }
  if (!res.ok) { const err = new Error(data.error || `Ошибка ${res.status}`); err.details = data.details; throw err; }
  return data;
}

function h(tag, props = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === 'class') el.className = v;
    else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (k in el && k !== 'list') el[k] = v;
    else el.setAttribute(k, v);
  }
  for (const c of children.flat()) if (c !== null && c !== undefined) el.append(c);
  return el;
}

const getPath = (path) => path.split('.').reduce((o, k) => o[k], cfg);
function setPath(path, value) {
  const keys = path.split('.');
  const last = keys.pop();
  keys.reduce((o, k) => o[k], cfg)[last] = value;
  changed();
}

function changed() {
  dirty = true;
  $('#save-state').textContent = 'Сохраняем…';
  renderPreview();
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveDraft, 500);
}

async function saveDraft() {
  clearTimeout(saveTimer);
  try {
    const { errors } = await api('/admin/api/draft', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(cfg) });
    dirty = false;
    $('#save-state').textContent = 'Черновик сохранён';
    showErrors(errors);
  } catch (e) { $('#save-state').textContent = `Не сохранено: ${e.message}`; }
}

function showErrors(errors) {
  const box = $('#errors');
  box.replaceChildren();
  box.hidden = !errors.length;
  $('#publish').disabled = errors.length > 0;
  if (errors.length) box.append(h('ul', {}, errors.slice(0, 8).map((e) => h('li', {}, `${e.path}: ${e.message}`))));
}

function field(label, path, attrs = {}) {
  return h('label', {}, label, h('input', { value: getPath(path) ?? '', oninput: (e) => setPath(path, attrs.type === 'number' ? Number(e.target.value) : e.target.value), ...attrs }));
}
function select(label, path, options) {
  const el = h('select', { onchange: (e) => setPath(path, e.target.value) }, Object.entries(options).map(([v, t]) => h('option', { value: v }, t)));
  el.value = getPath(path);
  return h('label', {}, label, el);
}
function check(label, path) {
  return h('label', { class: 'check' }, h('input', { type: 'checkbox', checked: getPath(path), onchange: (e) => setPath(path, e.target.checked) }), label);
}
function lines(label, get, set, hint) {
  return h('label', {}, label, h('textarea', { rows: 4, value: get().join('\n'), oninput: (e) => set(e.target.value.split('\n').map((s) => s.trim()).filter(Boolean)) }), hint ? h('p', { class: 'hint' }, hint) : null);
}
function card(title, ...children) { return h('div', { class: 'card' }, h('h2', {}, title), ...children); }

function sortable(items, render, onMove) {
  const list = h('div', { class: 'list' });
  let from = null;
  items.forEach((item, i) => {
    const el = render(item, i);
    // Перетаскивается только ручка, чтобы в полях можно было выделять текст.
    el.querySelector('.handle').draggable = true;
    el.addEventListener('dragstart', (e) => {
      from = i; el.classList.add('dragging'); e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', String(i)); e.dataTransfer.setDragImage(el, 16, 16);
    });
    el.addEventListener('dragend', () => el.classList.remove('dragging'));
    el.addEventListener('dragover', (e) => { e.preventDefault(); el.classList.add('drop'); });
    el.addEventListener('dragleave', () => el.classList.remove('drop'));
    el.addEventListener('drop', (e) => { e.preventDefault(); el.classList.remove('drop'); if (from !== null && from !== i) onMove(from, i); from = null; });
    list.append(el);
  });
  return list;
}
function move(arr, a, b) { if (b < 0 || b >= arr.length) return; arr.splice(b, 0, arr.splice(a, 1)[0]); changed(); renderForm(); }
const moveButtons = (arr, i) => [
  h('button', { class: 'icon', type: 'button', title: 'Выше', 'aria-label': 'Выше', disabled: i === 0, onclick: () => move(arr, i, i - 1) }, '↑'),
  h('button', { class: 'icon', type: 'button', title: 'Ниже', 'aria-label': 'Ниже', disabled: i === arr.length - 1, onclick: () => move(arr, i, i + 1) }, '↓'),
];

function colorField(key) {
  const path = `brand.colors.${key}`;
  const text = h('input', { value: getPath(path), maxLength: 7, oninput: (e) => { setPath(path, e.target.value); if (/^#[0-9a-f]{6}$/i.test(e.target.value)) picker.value = e.target.value; } });
  const picker = h('input', { type: 'color', value: getPath(path), 'aria-label': COLOR_NAMES[key], oninput: (e) => { text.value = e.target.value; setPath(path, e.target.value); } });
  return h('label', {}, COLOR_NAMES[key], h('div', { class: 'color' }, picker, text));
}

function renderBrand() {
  const blocks = cfg.screens.homeBlocks;
  const hidden = Object.keys(BLOCK_NAMES).filter((b) => !blocks.includes(b));
  const logoInput = h('input', { type: 'file', accept: 'image/png,image/jpeg,image/webp', onchange: (e) => uploadImage(e, 'logoUrl') });
  const backgroundInput = h('input', { type: 'file', accept: 'image/png,image/jpeg,image/webp', onchange: (e) => uploadImage(e, 'backgroundUrl') });
  return [
    card('Бренд', h('div', { class: 'grid' }, field('Название приложения', 'brand.appName', { maxLength: 40 }),
      h('label', {}, 'Логотип (PNG, JPG или WebP до 5 МБ)', logoInput),
      field('Адрес логотипа', 'brand.logoUrl', { placeholder: 'https://…' }),
      field('Скругление карточек', 'brand.cornerRadius', { type: 'number', min: 0, max: 40 }),
      select('Форма кнопки подключения', 'brand.connectButton', { circle: 'Круг', pill: 'Широкая' }))),
    card('Фоновое изображение', h('div', { class: 'grid' }, (() => {
        const el = h('select', { onchange: (ev) => { backgroundSize = ev.target.value; } },
          [['720x1280', '720 × 1280, быстрая загрузка'], ['1080x1920', '1080 × 1920, рекомендуется'], ['1440x2560', '1440 × 2560, высокое качество'], ['1920x1080', '1920 × 1080, для Windows'], ['original', 'Как в файле']].map(([v, t]) => h('option', { value: v }, t)));
        el.value = backgroundSize;
        return h('label', {}, 'Разрешение при загрузке', el);
      })(),
      h('label', {}, 'Файл (PNG, JPG или WebP)', backgroundInput),
      field('Адрес изображения', 'brand.backgroundUrl', { placeholder: 'https://…' }),
      field('Затемнение, %', 'brand.backgroundDim', { type: 'number', min: 0, max: 90 })),
      cfg.brand.backgroundUrl ? h('button', { type: 'button', onclick: () => { cfg.brand.backgroundUrl = ''; changed(); renderForm(); } }, 'Убрать фон') : null,
      h('p', { class: 'hint' }, 'Выберите разрешение, затем файл: края обрежутся по центру. Чтобы сменить разрешение, загрузите картинку заново. Затемнение делает текст читаемым.')),
    card('Цвета', h('button', { type: 'button', onclick: () => {
      Object.assign(cfg.brand.colors, { primary: '#2F7BFF', accent: '#8F67FF', onPrimary: '#FFFFFF', background: '#050B1E', surface: '#12234F', text: '#F3F7FF', muted: '#BFD7FF', success: '#65E6A8', danger: '#FF7A86' });
      changed();
      renderForm();
    } }, 'Применить цвета логотипа'), h('div', { class: 'grid' }, Object.keys(COLOR_NAMES).map(colorField))),
    card('Главный экран', h('p', { class: 'hint' }, 'Перетащите блоки, чтобы изменить порядок.'),
      sortable(blocks, (b, i) => h('div', { class: 'item' }, h('span', { class: 'handle', 'aria-hidden': 'true' }, '⠿'), h('span', { class: 'grow' }, BLOCK_NAMES[b]), moveButtons(blocks, i),
        h('button', { class: 'icon', type: 'button', onclick: () => { blocks.splice(i, 1); changed(); renderForm(); } }, 'Скрыть')), (a, b) => move(blocks, a, b)),
      hidden.length ? h('div', { class: 'row wrap' }, h('span', { class: 'muted' }, 'Скрыто:'), hidden.map((b) => h('button', { type: 'button', onclick: () => { blocks.push(b); changed(); renderForm(); } }, `+ ${BLOCK_NAMES[b]}`))) : null),
    card('Тексты', h('div', { class: 'grid' }, Object.keys(TEXT_NAMES).map((k) => field(TEXT_NAMES[k], `brand.texts.${k}`, { maxLength: 60 })))),
  ];
}

let backgroundSize = '1080x1920';

/** Подгоняет картинку под выбранное разрешение, обрезая края по центру. */
async function resizeImage(file, size) {
  const [w, h] = size.split('x').map(Number);
  const bitmap = await createImageBitmap(file);
  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  const scale = Math.max(w / bitmap.width, h / bitmap.height);
  const dw = bitmap.width * scale;
  const dh = bitmap.height * scale;
  canvas.getContext('2d').drawImage(bitmap, (w - dw) / 2, (h - dh) / 2, dw, dh);
  bitmap.close();
  return new Promise((resolve, reject) => canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('Не удалось обработать картинку'))), 'image/jpeg', 0.88));
}

async function uploadImage(e, key) {
  const file = e.target.files[0];
  if (!file) return;
  try {
    const body = key === 'backgroundUrl' && backgroundSize !== 'original' ? await resizeImage(file, backgroundSize) : file;
    const { url } = await api('/admin/api/media', { method: 'POST', body });
    cfg.brand[key] = url;
    changed();
    renderForm();
  } catch (err) { $('#save-state').textContent = err.message; }
}

function ruleCard(rule, i) {
  const rules = cfg.routing.rules;
  const update = (k, v) => { rule[k] = v; changed(); };
  const type = h('select', { onchange: (e) => update('type', e.target.value) }, Object.entries(RULE_TYPES).map(([v, t]) => h('option', { value: v }, t)));
  type.value = rule.type;
  const action = h('select', { onchange: (e) => update('action', e.target.value) }, Object.entries(ACTIONS).map(([v, t]) => h('option', { value: v }, t)));
  action.value = rule.action;
  return h('div', { class: `rule${rule.enabled ? '' : ' off'}` },
    h('div', { class: 'rule-head' }, h('span', { class: 'handle', 'aria-hidden': 'true' }, '⠿'),
      h('input', { type: 'checkbox', checked: rule.enabled, 'aria-label': 'Правило включено', onchange: (e) => { update('enabled', e.target.checked); renderForm(); } }),
      h('input', { class: 'grow', value: rule.name, 'aria-label': 'Название правила', oninput: (e) => update('name', e.target.value) }),
      moveButtons(rules, i),
      h('button', { class: 'icon danger', type: 'button', title: 'Удалить', 'aria-label': 'Удалить правило', onclick: () => { rules.splice(i, 1); changed(); renderForm(); } }, '✕')),
    h('div', { class: 'rule-fields' }, h('label', {}, 'Что проверять', type), h('label', {}, 'Что делать', action)),
    lines('Значения, по одному в строке', () => rule.values, (v) => update('values', v)));
}

function addRule(p) {
  cfg.routing.rules.push({ id: `r${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`, enabled: true, name: p.name, type: p.type, values: p.values.slice(), action: p.action });
  changed();
  renderForm();
}

function renderRouting() {
  const rules = cfg.routing.rules;
  const a = cfg.routing.apps;
  return [
    card('Откуда брать правила', select('Источник', 'routing.source', { subscription: 'Из JSON-подписки Remnawave', editor: 'Из этого редактора' }),
      h('p', { class: 'hint' }, 'С источником «подписка» работают правила и DNS из шаблона XRAY_JSON. Правила ниже применяются, только если в подписке нет своих. Справа показан конфиг по правилам редактора.')),
    card('Правила', h('p', { class: 'hint' }, 'Правила проверяются сверху вниз, срабатывает первое подходящее.'),
      h('div', { class: 'row wrap' }, h('button', { type: 'button', class: 'primary', onclick: () => addRule({ name: 'Новое правило', type: 'domain', values: ['example.com'], action: 'proxy' }) }, '+ Правило'),
        PRESETS.map((p) => h('button', { type: 'button', onclick: () => addRule(p) }, `+ ${p.name}`))),
      h('div', { class: 'list' }, h('div'), sortable(rules, ruleCard, (x, y) => move(rules, x, y)))),
    card('Остальной трафик', h('div', { class: 'grid' }, select('Если ни одно правило не подошло', 'routing.defaultAction', ACTIONS),
      select('Как сверять домены с IP', 'routing.domainStrategy', { AsIs: 'Только по домену', IPIfNonMatch: 'По IP, если домен не подошёл', IPOnDemand: 'Сразу определять IP' }))),
    card('Приложения', h('div', { class: 'grid' }, select('Какие приложения идут через VPN', 'routing.apps.mode', { all: 'Все', include: 'Только из списка', exclude: 'Все, кроме списка' })),
      h('div', { class: 'row wrap' }, h('button', { type: 'button', onclick: () => {
        a.mode = 'exclude';
        a.packages = [...new Set([...a.packages, ...RU_APPS])];
        changed();
        renderForm();
      } }, '+ Российские приложения мимо VPN')),
      lines('Имена пакетов, по одному в строке', () => a.packages, (v) => { a.packages = v; changed(); }, 'Действует на Android. Имя пакета видно в адресе приложения в Google Play или RuStore. Проверьте список на устройстве: при неверном имени приложение пойдёт через VPN.')),
  ];
}

function renderXray() {
  const s = cfg.xray.sniffing;
  const overlay = h('textarea', { rows: 8, value: JSON.stringify(cfg.xray.advancedOverlay, null, 2), oninput: (e) => {
    try { cfg.xray.advancedOverlay = JSON.parse(e.target.value || '{}'); overlayError.textContent = ''; changed(); } catch (err) { overlayError.textContent = `Ошибка JSON: ${err.message}`; }
  } });
  const overlayError = h('p', { class: 'error', role: 'alert' });
  return [
    card('Общее', h('div', { class: 'grid' }, select('Уровень логов', 'xray.logLevel', { none: 'Выключены', error: 'Ошибки', warning: 'Предупреждения', info: 'Подробно', debug: 'Отладка' }),
      field('MTU туннеля', 'xray.tunMtu', { type: 'number', min: 1280, max: 9000 }))),
    card('DNS', h('div', { class: 'grid' }, select('Тип запросов', 'xray.dns.queryStrategy', { UseIP: 'IPv4 и IPv6', UseIPv4: 'Только IPv4', UseIPv6: 'Только IPv6' })),
      lines('Серверы, по одному в строке', () => cfg.xray.dns.servers, (v) => { cfg.xray.dns.servers = v; changed(); })),
    card('Определение трафика (sniffing)', check('Включить', 'xray.sniffing.enabled'), check('Использовать только для маршрутизации', 'xray.sniffing.routeOnly'),
      h('div', { class: 'row wrap' }, ['http', 'tls', 'quic', 'fakedns'].map((p) => h('label', { class: 'check' }, h('input', { type: 'checkbox', checked: s.destOverride.includes(p), onchange: (e) => { s.destOverride = e.target.checked ? [...s.destOverride, p] : s.destOverride.filter((x) => x !== p); changed(); } }), p)))),
    card('Mux', check('Включить', 'xray.mux.enabled'), h('p', { class: 'hint' }, 'Для серверов с XTLS Vision приложение отключит Mux автоматически.'), field('Одновременных потоков', 'xray.mux.concurrency', { type: 'number', min: 1, max: 1024 })),
    card('Фрагментация TLS', check('Включить', 'xray.fragment.enabled'), h('div', { class: 'grid' }, field('Пакеты', 'xray.fragment.packets'), field('Длина', 'xray.fragment.length'), field('Интервал, мс', 'xray.fragment.interval'))),
    card('Дополнительный JSON', h('p', { class: 'hint' }, 'Объединяется с итоговым конфигом. Можно менять log, dns, policy, stats и fakedns.'), overlay, overlayError),
  ];
}

const s2 = (v) => Number.isFinite(v) && v !== 0;

function renderService() {
  const versions = h('div', { class: 'list' }, h('p', { class: 'muted' }, 'Загрузка…'));
  api('/admin/api/versions').then(({ versions: list }) => {
    versions.replaceChildren(...(list.length ? list.map((v) => h('div', { class: 'item' }, h('span', { class: 'grow' }, `Версия ${v.version} · ${new Date(v.publishedAt).toLocaleString('ru-RU')}${v.note ? ` · ${v.note}` : ''}`),
      h('button', { type: 'button', onclick: async () => { const { draft } = await api(`/admin/api/versions/${v.version}/restore`, { method: 'POST' }); cfg = draft;
    cfg.ping = cfg.ping || { method: 'get', url: 'https://www.gstatic.com/generate_204' }; if (cfg.login && cfg.login.subscriptionKey === undefined) cfg.login.subscriptionKey = true; await saveDraft(); renderForm(); renderPreview(); } }, 'В черновик'))) : [h('p', { class: 'muted' }, 'Публикаций пока нет.')]));
  }).catch((e) => versions.replaceChildren(h('p', { class: 'error' }, e.message)));
  return [
    card('Подключение к боту', h('div', { class: 'grid' }, select('Бот продаж', 'api.botType', { bedolaga: 'Bedolaga', stealthnet: 'STEALTHNET' }),
      field('Адрес API', 'api.cabinetBaseUrl', { placeholder: 'https://панель.example.com/api', oninput: (e) => setPath('api.cabinetBaseUrl', e.target.value.trim()) })),
      h('p', { class: 'hint' }, 'Bedolaga: включите CABINET_ENABLED=true. STEALTHNET: адрес панели с /api на конце и выключенное шифрование ссылок Happ. После смены бота пользователям нужно войти заново.')),
    card('Уведомления об окончании подписки', check('Включить', 'notifications.enabled'), check('Сообщать, когда срок закончился', 'notifications.notifyExpired'),
      field('За сколько дней предупреждать, через запятую', 'notifications.daysBefore', { value: cfg.notifications.daysBefore.join(', '), oninput: (e) => setPath('notifications.daysBefore', e.target.value.split(',').map((s) => Number(s.trim())).filter((v) => s2(v))) }),
      field('Заголовок', 'notifications.title', { maxLength: 200 }), field('Текст перед окончанием', 'notifications.expiring', { maxLength: 200 }), field('Текст после окончания', 'notifications.expired', { maxLength: 200 }),
      h('p', { class: 'hint' }, 'В текст можно вставить {days} и {name}: число дней и название подписки.')),
    card('Проверка пинга серверов', select('Способ', 'ping.method', { get: 'GET-запрос через сервер: показывает реальную скорость отклика', tcp: 'TCP: только соединение с сервером, быстрее и без запуска ядра' }),
      field('Адрес для GET-запроса', 'ping.url', { placeholder: 'https://www.gstatic.com/generate_204', oninput: (e) => setPath('ping.url', e.target.value.trim()) }),
      check('Проверять автоматически при открытии приложения (заметнее для провайдера: сразу соединяется со всеми серверами)', 'ping.auto'),
      h('p', { class: 'hint' }, 'Адрес должен быстро отвечать и быть доступен через сервер. При способе TCP он не используется. Клиенты получат изменения после публикации.')),
    card('Формат подписки', field('User-Agent при загрузке подписки', 'subscription.userAgent', { placeholder: 'Пусто: значение из сборки приложения' }),
      h('p', { class: 'hint' }, 'По этому значению правила ответа Remnawave решают, отдавать XRAY_JSON или обычные ссылки. Создайте в панели правило с XRAY_JSON для этого значения.')),
    card('Способы входа', check('Через Telegram', 'login.telegram'), check('По email и паролю', 'login.email'), check('По ключу подписки (только STEALTHNET)', 'login.subscriptionKey'), check('Регистрация новых пользователей по email', 'login.registration')),
    card('Поддержка', check('Обращения в приложении', 'support.tickets'), h('p', { class: 'hint' }, 'Сообщения приходят в тикеты вашего бота. Тикеты должны быть включены в его настройках.'),
      field('Ссылка на поддержку, например в Telegram', 'brand.supportUrl', { placeholder: 'https://t.me/… или tg://…' })),
    card('О проекте', h('label', {}, 'Описание', h('textarea', { rows: 4, value: cfg.about.description, oninput: (e) => setPath('about.description', e.target.value) })),
      h('div', { class: 'grid' }, field('Сайт', 'about.siteUrl', { placeholder: 'https://…' }), field('Контакты', 'about.contactUrl', { placeholder: 'https://t.me/…' }),
        field('Ссылка на политику', 'about.privacyUrl', { placeholder: 'https://…' }), field('Ссылка на оферту', 'about.offerUrl', { placeholder: 'https://…' })),
      h('label', {}, 'Текст политики конфиденциальности', h('textarea', { rows: 6, value: cfg.about.privacyText, oninput: (e) => setPath('about.privacyText', e.target.value) })),
      h('label', {}, 'Текст публичной оферты', h('textarea', { rows: 6, value: cfg.about.offerText, oninput: (e) => setPath('about.offerText', e.target.value) })),
      h('p', { class: 'hint' }, 'Если задан текст, он откроется прямо в приложении. Иначе приложение откроет ссылку. Текст документов должен подготовить или проверить юрист.')),
    card('История публикаций', versions),
  ];
}

function renderPosts() {
  const botToken = h('input', { type: 'password', autocomplete: 'off', placeholder: 'Токен @maninmbot', 'aria-label': 'Токен бота @maninmbot' });
  const botStatus = h('p', { class: 'hint', role: 'status' }, 'Проверка подключения…');
  const showBotStatus = (s) => {
    if (!s.configured) { botStatus.textContent = 'Бот пока не подключён.'; return; }
    const d = s.delivery;
    const status = !d ? 'Проверка доставки ещё не выполнена.'
      : d.state === 'connected' ? (d.hasDeliveryError ? 'Адрес доставки подключён, но Telegram сообщает об ошибках. Проверьте сервер.' : 'Доставка подключена.')
      : d.state === 'missing' ? 'У Telegram не задан адрес доставки. Нажмите «Подключить новости Telegram» для восстановления.'
      : d.state === 'external' ? 'Бот подключён к другому сервису. Его адрес доставки сохранён; используйте отдельного бота.'
      : 'Не удалось проверить соединение с Telegram. Повторите проверку позже.';
    botStatus.textContent = `@maninmbot, тема 475. ${status}${s.lastMessageAt ? ` Последнее сообщение: ${new Date(s.lastMessageAt).toLocaleString('ru-RU')}` : ' Полученных сообщений пока нет.'}`;
  };
  api('/admin/api/integrations/telegram').then(showBotStatus).catch((e) => { botStatus.textContent = e.message; });
  const connectBot = h('button', { class: 'primary', type: 'button', onclick: async () => {
    connectBot.disabled = true; botStatus.textContent = 'Проверяем бота и доступ к теме…';
    try {
      const result = await api('/admin/api/integrations/telegram', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: botToken.value }) });
      botToken.value = ''; showBotStatus(result);
    } catch (e) { botStatus.textContent = e.message; } finally { connectBot.disabled = false; }
  } }, 'Подключить новости Telegram');
  const title = h('input', { maxLength: 120 });
  const text = h('textarea', { rows: 5, maxLength: 4000 });
  const url = h('input', { placeholder: 'https://… (необязательно)' });
  const notify = h('input', { type: 'checkbox', checked: true });
  const news = h('input', { type: 'checkbox', checked: true });
  const status = h('p', { class: 'hint', role: 'status' });
  const list = h('div', { class: 'list' }, h('p', { class: 'muted' }, 'Загрузка…'));
  const load = () => api('/admin/api/posts').then(({ posts }) => {
    list.replaceChildren(...(posts.length ? posts.map((p) => h('div', { class: 'item' },
      h('span', { class: 'grow' }, h('strong', {}, p.title), h('br'), `${new Date(p.createdAt).toLocaleString('ru-RU')} · ${[p.notify ? 'уведомление' : '', p.news ? 'новости' : ''].filter(Boolean).join(', ')}`),
      h('button', { type: 'button', class: 'danger', onclick: async () => {
        if (!window.confirm(`Удалить «${p.title}»?`)) return;
        try { await api(`/admin/api/posts/${p.id}`, { method: 'DELETE' }); await load(); } catch (e) { status.textContent = e.message; }
      } }, 'Удалить'))) : [h('p', { class: 'muted' }, 'Записей пока нет.')]));
  }).catch((e) => list.replaceChildren(h('p', { class: 'error' }, e.message)));
  load();
  const send = h('button', { class: 'primary', type: 'button', onclick: async () => {
    if (notify.checked && !window.confirm('Отправить уведомление всем пользователям приложения?')) return;
    status.textContent = '';
    send.disabled = true;
    try {
      await api('/admin/api/posts', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ title: title.value, text: text.value, url: url.value.trim(), notify: notify.checked, news: news.checked }) });
      title.value = ''; text.value = ''; url.value = '';
      status.textContent = 'Отправлено.';
      await load();
    } catch (e) { status.textContent = e.message; } finally { send.disabled = false; }
  } }, 'Отправить');
  return [
    card('Новости из Telegram', h('p', {}, 'Источник: @KVN_from_Uncle_Misha, тема 475. Добавьте @maninmbot администратором группы и введите его токен здесь. Токен сохраняется только на сервере.'),
      h('label', {}, 'Токен @maninmbot', botToken), connectBot, botStatus,
      h('p', { class: 'hint' }, 'Новые тексты и ссылки появятся в новостях с уведомлением. Вложения открываются в исходном сообщении. История до подключения автоматически ботом не выгружается. При открытом приложении доставка обычно занимает до минуты; фоновые уведомления зависят от Android.')),
    card('Новая запись', h('label', {}, 'Заголовок', title), h('label', {}, 'Текст', text), h('label', {}, 'Ссылка', url),
      h('label', { class: 'check' }, notify, 'Уведомление на устройства'), h('label', { class: 'check' }, news, 'Показать на вкладке «Новости»'),
      h('p', { class: 'hint' }, 'Уведомление доходит в течение минуты при открытом приложении и обычно за 15–30 минут в фоне. Удаление не отзывает уже показанное уведомление.'), send, status),
    card('Отправленные', list),
  ];
}

function formatSize(bytes) { return `${Math.round(bytes / 1048576)} МБ`; }

function renderUpdates() {
  const box = h('div', { class: 'form' }, h('p', { class: 'muted' }, 'Загрузка…'));
  const message = h('p', { class: 'hint', role: 'status' });
  const notes = h('textarea', { rows: 3, placeholder: 'Что нового. Клиенты увидят этот текст.' });
  const mandatory = h('input', { type: 'checkbox' });
  const act = async (fn) => {
    message.textContent = '';
    try { await fn(); } catch (e) { message.textContent = e.message; }
  };
  const json = { 'Content-Type': 'application/json' };
  const load = () => api('/admin/api/releases').then(({ releases, published, buildConfigured }) => {
    const buildBtn = h('button', { class: 'primary', type: 'button', disabled: !buildConfigured, onclick: () => act(async () => {
      const { actionsUrl } = await api('/admin/api/releases/build', { method: 'POST', headers: json, body: '{}' });
      message.replaceChildren('Сборка запущена. Она появится в списке, когда закончится. Ход сборки: ', h('a', { href: actionsUrl, target: '_blank', rel: 'noopener' }, 'GitHub Actions'));
    }) }, 'Собрать с новым ядром');
    box.replaceChildren(
      card('Новая сборка', h('p', { class: 'hint' }, 'Запускает сборку приложения с последним выпуском ядра Xray. Клиенты ничего не получат, пока вы не опубликуете её ниже.'), buildBtn,
        buildConfigured ? null : h('p', { class: 'hint' }, 'Кнопка заработает, когда на сервере будут заданы GITHUB_REPO и GITHUB_TOKEN.'), message),
      card('Публикация', h('label', {}, 'Описание обновления', notes), h('label', { class: 'check' }, mandatory, 'Обязательное: без установки приложением нельзя пользоваться'),
        published ? h('div', { class: 'row wrap' }, h('span', {}, `Сейчас опубликована сборка ${published.versionCode}${published.mandatory ? ', обязательная' : ''}.`),
          h('button', { type: 'button', onclick: () => act(async () => { await api('/admin/api/releases/unpublish', { method: 'POST', headers: json, body: '{}' }); await load(); }) }, 'Снять с публикации')) : h('p', { class: 'muted' }, 'Сейчас обновление не опубликовано.')),
      card('Прямые ссылки на скачивание',
        h('p', { class: 'hint' }, 'Ссылки постоянные и всегда отдают опубликованную версию. Их можно разместить на сайте и в боте.'),
        ...[['Android', 'android.apk'], ['Windows', 'windows.msi']].map(([title, file]) => {
          const link = `${location.origin}/download/${file}`;
          const ready = published && (file === 'android.apk' || (releases.find((r) => r.versionCode === published.versionCode) || {}).windows);
          return h('div', { class: 'row wrap' }, h('a', { class: 'grow', href: link }, `${title}: ${link}`),
            h('span', { class: 'muted' }, ready ? '' : 'файла пока нет'),
            h('button', { type: 'button', onclick: (e) => { navigator.clipboard.writeText(link).then(() => { e.target.textContent = 'Скопировано'; }).catch(() => { e.target.textContent = 'Выделите и скопируйте'; }); } }, 'Копировать'));
        })),
      card('Сборки', releases.length ? h('div', { class: 'list' }, releases.map((r) => h('div', { class: 'item' },
        h('span', { class: 'grow' }, `${r.versionName} (${r.versionCode}) · ядро ${r.coreVersion || 'неизвестно'} · ${formatSize(r.size)} · Windows: ${r.windows ? formatSize(r.windows.size) : 'нет'} · ${new Date(r.uploadedAt).toLocaleString('ru-RU')}`),
        h('button', { type: 'button', class: published && published.versionCode === r.versionCode ? '' : 'primary', onclick: () => act(async () => {
          await api(`/admin/api/releases/${r.versionCode}/publish`, { method: 'POST', headers: json, body: JSON.stringify({ mandatory: mandatory.checked, notes: notes.value }) });
          await load();
          message.textContent = `Сборка ${r.versionCode} опубликована.`;
        }) }, published && published.versionCode === r.versionCode ? 'Обновить описание' : 'Опубликовать')))) : h('p', { class: 'muted' }, 'Сборок пока нет.')),
    );
  }).catch((e) => box.replaceChildren(h('p', { class: 'error' }, e.message)));
  load();
  return [box];
}

function renderForm() {
  const render = { brand: renderBrand, routing: renderRouting, xray: renderXray, service: renderService, updates: renderUpdates, posts: renderPosts }[tab];
  $('#form').replaceChildren(...render());
  document.querySelectorAll('.tabs button').forEach((b) => { const on = b.dataset.tab === tab; b.classList.toggle('active', on); b.setAttribute('aria-selected', on); });
  const showJson = tab === 'xray' || tab === 'routing';
  $('#phone-wrap').hidden = showJson || tab === 'updates' || tab === 'posts';
  $('#json-wrap').hidden = !showJson;
  if (tab !== 'updates' && tab !== 'posts') renderPreview();
}

function renderPhone() {
  const b = cfg.brand;
  const t = b.texts;
  const blocks = {
    status: () => h('div', { class: 'p-status' }, t.connected),
    connect: () => h('div', { class: 'p-connect-wrap' }, h('button', { type: 'button', tabIndex: -1, class: `p-connect ${b.connectButton}` }, t.disconnect)),
    server: () => h('div', { class: 'p-card' }, h('small', {}, 'Сервер'), 'Нидерланды'),
    traffic: () => h('div', { class: 'p-card' }, h('small', {}, 'Трафик'), '38 из 100 ГБ', h('div', { class: 'p-bar' }, h('i'))),
    expiry: () => h('div', { class: 'p-card' }, h('small', {}, 'Подписка'), 'Осталось 24 дня'),
    buy: () => h('div', { class: 'p-btn' }, t.buy),
    support: () => h('div', { class: 'p-link' }, t.support),
  };
  const logo = h('img', { class: 'p-logo', src: b.logoUrl || '/brand-logo.png', alt: '' });
  const screen = h('div', { class: 'screen' }, h('div', { class: 'p-head' }, logo, b.appName), cfg.screens.homeBlocks.map((k) => blocks[k]()));
  const css = { '--p-bg': b.colors.background, '--p-text': b.colors.text, '--p-primary': b.colors.primary, '--p-accent': b.colors.accent, '--p-on': b.colors.onPrimary, '--p-surface': b.colors.surface, '--p-muted': b.colors.muted, '--p-success': b.colors.success, '--p-r': `${b.cornerRadius}px` };
  for (const [k, v] of Object.entries(css)) screen.style.setProperty(k, v);
  if (b.backgroundUrl) {
    const dim = Math.min(90, Math.max(0, Number(b.backgroundDim) || 0)) / 100;
    screen.style.setProperty('background-image', `linear-gradient(rgba(0,0,0,${dim}),rgba(0,0,0,${dim})),url("${encodeURI(b.backgroundUrl)}")`);
    screen.style.setProperty('background-size', 'cover');
    screen.style.setProperty('background-position', 'center');
  }
  $('#phone-wrap').replaceChildren(h('div', { class: 'phone' }, screen));
}

function renderPreview() {
  if (tab === 'updates' || tab === 'posts') return;
  if ($('#phone-wrap').hidden) {
    try { $('#json-preview').textContent = JSON.stringify(XrayBuilder.buildXrayConfig(cfg, SAMPLE_OUTBOUND), null, 2); }
    catch (e) { $('#json-preview').textContent = `Не удалось собрать: ${e.message}`; }
  } else renderPhone();
}

async function start() {
  try {
    const { draft, errors } = await api('/admin/api/draft');
    cfg = draft;
    cfg.ping = cfg.ping || { method: 'get', url: 'https://www.gstatic.com/generate_204' }; if (cfg.login && cfg.login.subscriptionKey === undefined) cfg.login.subscriptionKey = true;
    $('#login').hidden = true;
    $('#app').hidden = false;
    showErrors(errors);
    renderForm();
  } catch { logout(); }
}

function logout() {
  token = '';
  sessionStorage.removeItem('editor-token');
  $('#app').hidden = true;
  $('#login').hidden = false;
}

$('#login-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  $('#login-error').textContent = '';
  try {
    ({ token } = await api('/admin/api/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ password: $('#password').value }) }));
    sessionStorage.setItem('editor-token', token);
    $('#password').value = '';
    await start();
  } catch (err) { $('#login-error').textContent = err.message; }
});
document.querySelectorAll('.tabs button').forEach((b) => b.addEventListener('click', () => { tab = b.dataset.tab; renderForm(); }));
$('#publish').addEventListener('click', async () => {
  await saveDraft();
  try {
    const { config } = await api('/admin/api/publish', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
    cfg = config;
    cfg.ping = cfg.ping || { method: 'get', url: 'https://www.gstatic.com/generate_204' }; if (cfg.login && cfg.login.subscriptionKey === undefined) cfg.login.subscriptionKey = true;
    $('#save-state').textContent = `Опубликована версия ${config.version}`;
    renderForm();
  } catch (e) { $('#save-state').textContent = e.message; if (e.details) showErrors(e.details); }
});
window.addEventListener('beforeunload', (e) => { if (dirty) e.preventDefault(); });
if (token) start(); else logout();
