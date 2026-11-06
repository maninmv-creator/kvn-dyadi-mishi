'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const WEBHOOK = 'https://app.unclemisha.ru/integrations/telegram';
const GROUP = 'KVN_from_Uncle_Misha';
const TOPIC = 475;

function parts(text) {
  const out = []; let chunk = '';
  for (const character of text) {
    if (chunk.length + character.length > 3900) { out.push(chunk); chunk = ''; }
    chunk += character;
  }
  if (chunk) out.push(chunk);
  return out;
}

class TelegramNews {
  constructor(dataDir, store, fetchImpl = fetch) {
    this.file = path.join(dataDir, 'telegram-news.json');
    this.store = store;
    this.fetch = fetchImpl;
    this.config = null;
    this.delivery = null;
    if (fs.existsSync(this.file)) this.config = JSON.parse(fs.readFileSync(this.file, 'utf8'));
  }

  save(value) {
    const tmp = `${this.file}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(value), { mode: 0o600 });
    fs.renameSync(tmp, this.file);
    fs.chmodSync(this.file, 0o600);
    this.config = value;
  }

  status() {
    return { configured: Boolean(this.config), botUsername: 'maninmbot', groupUsername: GROUP, topicId: TOPIC,
      lastMessageAt: this.config?.lastMessageAt || null, delivery: this.delivery };
  }

  async checkDelivery(repairMissing = false) {
    const config = this.config;
    if (!config) return this.status();
    const checkedAt = new Date().toISOString();
    try {
      let info = await this.call(config.token, 'getWebhookInfo');
      if (this.config !== config) return this.status();
      // Restore only a missing receiver. A webhook belonging to another service is retained.
      if (!info.url && repairMissing) {
        await this.call(config.token, 'setWebhook', { url: WEBHOOK, secret_token: config.secret,
          allowed_updates: ['message', 'edited_message'], drop_pending_updates: false });
        info = await this.call(config.token, 'getWebhookInfo');
      }
      if (this.config === config) this.delivery = {
        state: info.url === WEBHOOK ? 'connected' : info.url ? 'external' : 'missing',
        checkedAt, pending: Number(info.pending_update_count) || 0,
        hasDeliveryError: Boolean(info.last_error_message),
      };
    } catch (_) {
      if (this.config === config) this.delivery = { state: 'error', checkedAt };
    }
    return this.status();
  }

  authorized(secret) {
    if (!this.config?.secret || typeof secret !== 'string') return false;
    const hash = (s) => crypto.createHash('sha256').update(s).digest();
    return crypto.timingSafeEqual(hash(secret), hash(this.config.secret));
  }

  async call(token, method, data = {}) {
    let result;
    try {
      const response = await this.fetch(`https://api.telegram.org/bot${token}/${method}`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data),
        signal: AbortSignal.timeout(15000),
      });
      result = await response.json();
    } catch (_) { throw new Error('Не удалось связаться с Telegram. Повторите позже.'); }
    if (!result.ok) throw new Error('Telegram отклонил запрос. Проверьте токен и доступ бота к группе.');
    return result.result;
  }

  async connect(rawToken) {
    const token = String(rawToken || '').trim() || this.config?.token;
    if (!token || !/^\d+:[A-Za-z0-9_-]{30,}$/.test(token)) throw new Error('Введите действительный токен @maninmbot.');
    const me = await this.call(token, 'getMe');
    if (me.username?.toLowerCase() !== 'maninmbot') throw new Error('Нужен токен именно @maninmbot.');
    const chat = await this.call(token, 'getChat', { chat_id: `@${GROUP}` });
    const member = await this.call(token, 'getChatMember', { chat_id: chat.id, user_id: me.id });
    if (member.status !== 'administrator' && !(member.status === 'member' && me.can_read_all_group_messages)) {
      throw new Error('Добавьте @maninmbot администратором группы с доступом к сообщениям.');
    }
    const current = await this.call(token, 'getWebhookInfo');
    if (current.url && current.url !== WEBHOOK) throw new Error('Этот бот уже подключён к другому сервису. Его подключение не изменено.');
    const previous = this.config;
    const next = { token, secret: crypto.randomBytes(32).toString('base64url'), chatId: chat.id, topicId: TOPIC,
      connectedAt: previous?.connectedAt || Math.floor(Date.now() / 1000), lastMessageAt: previous?.lastMessageAt || null };
    this.save(next);
    try {
      await this.call(token, 'setWebhook', { url: WEBHOOK, secret_token: next.secret,
        allowed_updates: ['message', 'edited_message'], drop_pending_updates: false });
    } catch (error) {
      if (previous) this.save(previous);
      else { fs.rmSync(this.file, { force: true }); this.config = null; }
      throw error;
    }
    this.delivery = { state: 'connected', checkedAt: new Date().toISOString(), pending: 0, hasDeliveryError: false };
    return this.status();
  }

  receive(update) {
    const message = update?.message || update?.edited_message;
    if (!this.config || !message || message.chat?.id !== this.config.chatId || message.message_thread_id !== this.config.topicId || !Number.isSafeInteger(message.message_id)) return { ok: true, imported: 0 };
    let text = String(message.text || message.caption || '').trim();
    for (const entity of [...(message.entities || []), ...(message.caption_entities || [])]) {
      if (typeof entity.url === 'string' && /^(https:\/\/|tg:\/\/)/.test(entity.url) && !text.includes(entity.url)) text += `\n${entity.url}`;
    }
    const attachment = message.photo ? 'Фото' : message.video ? 'Видео' : message.document ? 'Файл' : message.audio ? 'Аудио' : message.voice ? 'Голосовое сообщение' : null;
    if (attachment) text += `${text ? '\n\n' : ''}${attachment}: доступно в исходном сообщении Telegram.`;
    if (!text) return { ok: true, imported: 0 };
    const url = `https://t.me/${GROUP}/${TOPIC}/${message.message_id}`;
    const chunks = parts(text);
    const title = text.split('\n')[0].slice(0, 100).replace(/[\uD800-\uDBFF]$/, '');
    chunks.forEach((chunk, index) => this.store.upsertTelegramPost({
      title: `${title}${chunks.length > 1 ? ` (${index + 1}/${chunks.length})` : ''}`, text: chunk,
      url: `${url}${index ? `#part-${index + 1}` : ''}`, news: true,
      notify: index === 0 && message.date >= this.config.connectedAt,
      createdAt: Number.isSafeInteger(message.date) && Number.isFinite(new Date(message.date * 1000).getTime()) ? new Date(message.date * 1000).toISOString() : undefined,
    }));
    this.save({ ...this.config, lastMessageAt: new Date().toISOString() });
    return { ok: true, imported: chunks.length };
  }
}

module.exports = { TelegramNews, parts };
