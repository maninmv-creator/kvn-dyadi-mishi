'use strict';
const COLOR = /^#[0-9a-fA-F]{6}$/;
const COLOR_KEYS = ['primary', 'accent', 'onPrimary', 'background', 'surface', 'text', 'muted', 'success', 'danger'];
const TEXT_KEYS = ['connect', 'disconnect', 'connecting', 'connected', 'disconnected', 'loginTitle', 'buy', 'support'];
const BLOCKS = ['status', 'connect', 'server', 'traffic', 'expiry', 'buy', 'support'];
const RULE_TYPES = ['domain', 'geosite', 'ip', 'geoip', 'port', 'protocol'];
const ACTIONS = ['proxy', 'direct', 'block'];
const STRATEGIES = ['AsIs', 'IPIfNonMatch', 'IPOnDemand'];
const LOG_LEVELS = ['debug', 'info', 'warning', 'error', 'none'];
const QUERY = ['UseIP', 'UseIPv4', 'UseIPv6'];
const SNIFF = ['http', 'tls', 'quic', 'fakedns'];
const OVERLAY_KEYS = ['log', 'dns', 'policy', 'stats', 'fakedns'];
const RULE_VALUE = {
  domain: /^((domain|full|keyword|regexp):)?[^\s,]{1,253}$/,
  geosite: /^[a-z0-9!@._-]{1,64}$/i,
  ip: /^[0-9a-fA-F:.]+(\/\d{1,3})?$/,
  geoip: /^!?[a-z0-9_-]{1,32}$/i,
  port: /^\d{1,5}(-\d{1,5})?$/,
  protocol: /^(http|tls|quic|bittorrent)$/,
};

const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const isStr = (v, max = 500) => typeof v === 'string' && v.length <= max;

function isHttpsUrl(v) {
  if (typeof v !== 'string' || v !== v.trim()) return false;
  try { return new URL(v).protocol === 'https:'; } catch { return false; }
}

function validateConfig(c) {
  const e = [];
  const add = (path, msg) => e.push({ path, message: msg });
  if (!isObj(c)) return [{ path: '', message: 'Конфиг должен быть объектом' }];

  const b = c.brand;
  if (!isObj(b)) add('brand', 'Нет раздела');
  else {
    if (!isStr(b.appName, 40) || !b.appName.trim()) add('brand.appName', 'Укажите название до 40 символов');
    if (b.logoUrl !== '' && !(isStr(b.logoUrl, 2048) && (isHttpsUrl(b.logoUrl) || /^\/media\/[a-f0-9]+\.(png|jpg|webp)$/.test(b.logoUrl)))) add('brand.logoUrl', 'Нужен https-адрес или загруженный файл');
    if (b.backgroundUrl !== '' && !(isStr(b.backgroundUrl, 2048) && (isHttpsUrl(b.backgroundUrl) || /^\/media\/[a-f0-9]+\.(png|jpg|webp)$/.test(b.backgroundUrl)))) add('brand.backgroundUrl', 'Нужен https-адрес или загруженный файл');
    if (!Number.isInteger(b.backgroundDim) || b.backgroundDim < 0 || b.backgroundDim > 90) add('brand.backgroundDim', 'Затемнение от 0 до 90');
    for (const k of COLOR_KEYS) if (!b.colors || !COLOR.test(b.colors[k] || '')) add(`brand.colors.${k}`, 'Нужен цвет вида #RRGGBB');
    if (!Number.isInteger(b.cornerRadius) || b.cornerRadius < 0 || b.cornerRadius > 40) add('brand.cornerRadius', 'Скругление от 0 до 40');
    if (!['circle', 'pill'].includes(b.connectButton)) add('brand.connectButton', 'Выберите форму кнопки');
    if (b.supportUrl !== '' && !(isStr(b.supportUrl, 2048) && (isHttpsUrl(b.supportUrl) || /^tg:\/\//.test(b.supportUrl)))) add('brand.supportUrl', 'Нужна ссылка https:// или tg://');
    for (const k of TEXT_KEYS) if (!b.texts || !isStr(b.texts[k], 60) || !b.texts[k].trim()) add(`brand.texts.${k}`, 'Заполните текст до 60 символов');
  }

  const blocks = c.screens && c.screens.homeBlocks;
  if (!Array.isArray(blocks) || !blocks.every((x) => BLOCKS.includes(x)) || new Set(blocks).size !== blocks.length) add('screens.homeBlocks', 'Неверный список блоков');
  else if (!blocks.includes('connect')) add('screens.homeBlocks', 'На главном экране нужна кнопка подключения');

  if (!isObj(c.login) || typeof c.login.telegram !== 'boolean' || typeof c.login.email !== 'boolean') add('login', 'Неверные настройки входа');
  else if (!c.login.telegram && !c.login.email) add('login', 'Оставьте хотя бы один способ входа');
  else if (typeof c.login.registration !== 'boolean') add('login', 'Неверная настройка регистрации');

  if (!c.api || !isStr(c.api.cabinetBaseUrl, 2048) || !isHttpsUrl(c.api.cabinetBaseUrl)) add('api.cabinetBaseUrl', 'Нужен https-адрес API кабинета');

  if (!c.api || !['bedolaga', 'stealthnet'].includes(c.api.botType)) add('api.botType', 'Выберите бота продаж');

  const n = c.notifications;
  if (!isObj(n)) add('notifications', 'Нет раздела');
  else {
    if (typeof n.enabled !== 'boolean' || typeof n.notifyExpired !== 'boolean') add('notifications', 'Нужно да или нет');
    if (!Array.isArray(n.daysBefore) || !n.daysBefore.length || n.daysBefore.length > 10 || !n.daysBefore.every((d) => Number.isInteger(d) && d >= 1 && d <= 60)) add('notifications.daysBefore', 'Укажите дни от 1 до 60');
    for (const k of ['title', 'expiring', 'expired']) if (!isStr(n[k], 200) || !n[k].trim()) add(`notifications.${k}`, 'Заполните текст до 200 символов');
  }

  if (!isObj(c.support) || typeof c.support.tickets !== 'boolean') add('support.tickets', 'Нужно да или нет');

  if (!isObj(c.subscription) || !isStr(c.subscription.userAgent, 120) || !/^[\x20-\x7e]*$/.test(c.subscription.userAgent)) add('subscription.userAgent', 'Только латиница, цифры и знаки, до 120 символов');

  if (c.ping !== undefined) {
    if (!isObj(c.ping) || !['get', 'tcp'].includes(c.ping.method)) add('ping.method', 'Выберите способ проверки');
    else if (c.ping.auto !== undefined && typeof c.ping.auto !== 'boolean') add('ping.auto', 'Нужно да или нет');
    else if (!isStr(c.ping.url, 500) || !/^https?:\/\/[^\s]+$/.test(c.ping.url)) add('ping.url', 'Адрес должен начинаться с https:// или http://');
  }

  const about = c.about;
  if (!isObj(about)) add('about', 'Нет раздела');
  else {
    if (!isStr(about.description, 2000)) add('about.description', 'Описание до 2000 символов');
    for (const k of ['siteUrl', 'contactUrl', 'privacyUrl', 'offerUrl']) {
      if (about[k] !== '' && !(isStr(about[k], 2048) && (isHttpsUrl(about[k]) || /^tg:\/\/\S+$/.test(about[k])))) add(`about.${k}`, 'Нужна ссылка https:// или tg://');
    }
    for (const k of ['privacyText', 'offerText']) if (!isStr(about[k], 100000)) add(`about.${k}`, 'Текст до 100 000 символов');
  }

  const r = c.routing;
  if (!isObj(r)) add('routing', 'Нет раздела');
  else {
    if (!['subscription', 'editor'].includes(r.source)) add('routing.source', 'Выберите источник правил');
    if (!STRATEGIES.includes(r.domainStrategy)) add('routing.domainStrategy', 'Неизвестная стратегия');
    if (!ACTIONS.includes(r.defaultAction)) add('routing.defaultAction', 'Неизвестное действие');
    if (!Array.isArray(r.rules) || r.rules.length > 200) add('routing.rules', 'Нужен список до 200 правил');
    else {
      const ids = new Set();
      r.rules.forEach((rule, i) => {
        const p = `routing.rules.${i}`;
        if (!isObj(rule)) return add(p, 'Неверное правило');
        if (!isStr(rule.id, 64) || !rule.id || ids.has(rule.id)) add(`${p}.id`, 'Нужен уникальный id');
        ids.add(rule.id);
        if (typeof rule.enabled !== 'boolean') add(`${p}.enabled`, 'Нужно да или нет');
        if (!isStr(rule.name, 80)) add(`${p}.name`, 'Название до 80 символов');
        if (!ACTIONS.includes(rule.action)) add(`${p}.action`, 'Неизвестное действие');
        if (!RULE_TYPES.includes(rule.type)) return add(`${p}.type`, 'Неизвестный тип');
        if (!Array.isArray(rule.values) || !rule.values.length || rule.values.length > 2000) return add(`${p}.values`, 'Добавьте хотя бы одно значение');
        const bad = rule.values.find((v) => !isStr(v, 260) || !RULE_VALUE[rule.type].test(v));
        if (bad !== undefined) add(`${p}.values`, `Неверное значение: ${String(bad).slice(0, 60)}`);
      });
    }
    const a = r.apps;
    if (!isObj(a) || !['all', 'include', 'exclude'].includes(a.mode) || !Array.isArray(a.packages) || !a.packages.every((x) => /^[a-zA-Z][\w]*(\.[a-zA-Z_][\w]*)+$/.test(x))) add('routing.apps', 'Неверный список приложений');
    else if (a.mode === 'include' && !a.packages.length) add('routing.apps', 'Добавьте приложения, которые пойдут через VPN');
  }

  const x = c.xray;
  if (!isObj(x)) add('xray', 'Нет раздела');
  else {
    if (!LOG_LEVELS.includes(x.logLevel)) add('xray.logLevel', 'Неизвестный уровень');
    if (!x.dns || !Array.isArray(x.dns.servers) || !x.dns.servers.length || !x.dns.servers.every((s) => isStr(s, 200) && s.trim())) add('xray.dns.servers', 'Укажите DNS-серверы');
    if (!x.dns || !QUERY.includes(x.dns.queryStrategy)) add('xray.dns.queryStrategy', 'Неизвестная стратегия');
    if (!x.sniffing || typeof x.sniffing.enabled !== 'boolean' || typeof x.sniffing.routeOnly !== 'boolean' || !Array.isArray(x.sniffing.destOverride) || !x.sniffing.destOverride.every((s) => SNIFF.includes(s))) add('xray.sniffing', 'Неверный sniffing');
    if (!x.mux || typeof x.mux.enabled !== 'boolean' || !Number.isInteger(x.mux.concurrency) || x.mux.concurrency < 1 || x.mux.concurrency > 1024) add('xray.mux', 'Concurrency от 1 до 1024');
    const f = x.fragment;
    if (!f || typeof f.enabled !== 'boolean' || !/^(tlshello|\d+(-\d+)?)$/.test(f.packets || '') || !/^\d+(-\d+)?$/.test(f.length || '') || !/^\d+(-\d+)?$/.test(f.interval || '')) add('xray.fragment', 'Неверные параметры фрагментации');
    if (!Number.isInteger(x.tunMtu) || x.tunMtu < 1280 || x.tunMtu > 9000) add('xray.tunMtu', 'MTU от 1280 до 9000');
    if (!isObj(x.advancedOverlay)) add('xray.advancedOverlay', 'Нужен JSON-объект');
    else {
      const bad = Object.keys(x.advancedOverlay).filter((k) => !OVERLAY_KEYS.includes(k));
      if (bad.length) add('xray.advancedOverlay', `Запрещённые разделы: ${bad.join(', ')}. Можно: ${OVERLAY_KEYS.join(', ')}`);
    }
  }
  return e;
}

function validatePost(p) {
  if (!isObj(p)) return 'Неверные данные';
  if (!isStr(p.title, 120) || !p.title.trim()) return 'Заголовок: от 1 до 120 символов';
  if (!isStr(p.text, 4000) || !p.text.trim()) return 'Текст: от 1 до 4000 символов';
  if (p.url !== undefined && p.url !== '' && !(isStr(p.url, 2048) && (isHttpsUrl(p.url) || /^tg:\/\/\S+$/.test(p.url)))) return 'Ссылка должна начинаться с https:// или tg://';
  if (p.notify !== true && p.news !== true) return 'Выберите, где показать: уведомление или новости';
  return null;
}

module.exports = { validateConfig, validatePost, BLOCKS };
