'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { Store } = require('../src/store');
const { TelegramNews, parts } = require('../src/telegram-news');
const defaults = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/default-config.json')));

async function fixture(fn, responses = {}) {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'kvn-telegram-test-'));
  const store = new Store(directory, defaults);
  const calls = [];
  const fakeFetch = async (url, request) => {
    const method = new URL(url).pathname.split('/').pop();
    calls.push({ method, data: JSON.parse(request.body) });
    const values = { getMe: { id: 123, username: 'maninmbot' }, getChat: { id: -100123, is_forum: true },
      getChatMember: { status: 'administrator' }, getWebhookInfo: { url: '' }, setWebhook: true, ...responses };
    return { json: async () => ({ ok: true, result: typeof values[method] === 'function' ? values[method](calls) : values[method] }) };
  };
  const news = new TelegramNews(directory, store, fakeFetch);
  try { await fn(news, store, calls); }
  finally {
    assert.ok(path.resolve(directory).startsWith(path.resolve(os.tmpdir()) + path.sep));
    assert.ok(path.basename(directory).startsWith('kvn-telegram-test-'));
    fs.rmSync(directory, { recursive: true, force: true });
  }
}

test('Telegram: token stays private and webhook uses a secret', () => fixture(async (news, store, calls) => {
  const token = '123:' + 'a'.repeat(35);
  const status = await news.connect(token);
  assert.equal(status.configured, true);
  assert.ok(!JSON.stringify(status).includes(token));
  assert.equal(news.authorized('wrong'), false);
  assert.equal(news.authorized(news.config.secret), true);
  const call = calls.find((x) => x.method === 'setWebhook');
  assert.equal(call.data.url, 'https://app.unclemisha.ru/integrations/telegram');
  assert.equal(call.data.secret_token, news.config.secret);
  assert.equal(call.data.drop_pending_updates, false);
}));

test('Telegram: an existing external webhook is not replaced', () => fixture(async (news, store, calls) => {
  await assert.rejects(news.connect('123:' + 'b'.repeat(35)), /другому сервису/);
  assert.equal(news.config, null);
  assert.ok(!calls.some((x) => x.method === 'setWebhook'));
}, { getWebhookInfo: { url: 'https://another.example/webhook' } }));

test('Telegram: only the configured chat and topic are imported; retries and edits keep IDs', () => fixture(async (news, store) => {
  news.save({ secret: 'test-secret', chatId: -100123, topicId: 475, connectedAt: 1000 });
  const message = { chat: { id: -100123 }, message_thread_id: 475, message_id: 9579, date: 2000, text: 'Новое сообщение' };
  assert.equal(news.receive({ message: { ...message, chat: { id: -999 } } }).imported, 0);
  assert.equal(news.receive({ message: { ...message, message_thread_id: 999 } }).imported, 0);
  news.receive({ message });
  const id = store.posts[0].id;
  news.receive({ message });
  assert.equal(store.posts.length, 1);
  assert.equal(store.posts[0].notify, true);
  news.receive({ edited_message: { ...message, text: 'Исправленный текст' } });
  assert.equal(store.posts[0].id, id);
  assert.equal(store.posts[0].text, 'Исправленный текст');
  news.receive({ message: { ...message, message_id: 42, date: 900, text: 'Старая запись' } });
  assert.equal(store.posts.find((p) => p.text === 'Старая запись').notify, false);
  assert.equal(store.posts[0].id, id);
}));

test('Telegram: long text retains Unicode and hidden links without truncation', () => fixture(async (news, store) => {
  const text = '🐻'.repeat(2200);
  assert.equal(parts(text).join(''), text);
  assert.ok(parts(text).every((part) => part.length <= 3900));
  news.save({ secret: 'test', chatId: -100123, topicId: 475, connectedAt: 1 });
  news.receive({ message: { chat: { id: -100123 }, message_thread_id: 475, message_id: 5, date: 100,
    text: 'Подробности', entities: [{ type: 'text_link', url: 'https://example.com/info' }] } });
  assert.match(store.posts[0].text, /https:\/\/example.com\/info/);
}));

 test('Telegram: history is ordered by original date and forum aliases do not duplicate posts', () => fixture(async (news, store) => {
  const original = store.addPost({title:'Imported',text:'Old',url:'https://t.me/KVN_from_Uncle_Misha/475/9579',news:true});
  store.upsertTelegramPost({title:'Original',text:'Corrected',url:'https://t.me/KVN_from_Uncle_Misha/9579',createdAt:'2026-11-04T02:32:00.000Z',notify:false});
  store.upsertTelegramPost({title:'New',text:'New',url:'https://t.me/KVN_from_Uncle_Misha/9999',createdAt:'2026-11-05T02:32:00.000Z',notify:false});
  assert.equal(store.posts.length,2);
  assert.equal(store.posts[0].title,'New');
  assert.equal(store.posts[1].id,original.id);
  assert.equal(store.posts[1].createdAt,'2026-11-04T02:32:00.000Z');
}));

test('Telegram: missing receiver is reported instead of claiming a live connection', () => fixture(async (news, store, calls) => {
  news.save({ token: '123:' + 'a'.repeat(35), secret: 'private-secret', chatId: -100123, topicId: 475 });
  const status = await news.checkDelivery();
  assert.equal(status.delivery.state, 'missing');
  assert.ok(!calls.some(c => c.method === 'setWebhook'));
  assert.ok(!JSON.stringify(status).includes('private-secret'));
}));

test('Telegram: missing receiver recovers without dropping news or rotating the secret', () => fixture(async (news, store, calls) => {
  news.save({ token: '123:' + 'a'.repeat(35), secret: 'kept-secret', chatId: -100123, topicId: 475 });
  const status = await news.checkDelivery(true);
  assert.equal(status.delivery.state, 'connected');
  const set = calls.find(c => c.method === 'setWebhook');
  assert.equal(set.data.secret_token, 'kept-secret');
  assert.equal(set.data.drop_pending_updates, false);
}, { getWebhookInfo: calls => ({ url: calls.some(c => c.method === 'setWebhook') ? 'https://app.unclemisha.ru/integrations/telegram' : '', pending_update_count: 2 }) }));

test('Telegram: automatic repair retains another service receiver', () => fixture(async (news, store, calls) => {
  news.save({ token: '123:' + 'a'.repeat(35), secret: 'secret', chatId: -100123, topicId: 475 });
  const status = await news.checkDelivery(true);
  assert.equal(status.delivery.state, 'external');
  assert.ok(!calls.some(c => c.method === 'setWebhook'));
}, { getWebhookInfo: { url: 'https://another.example/receiver' } }));

test('Telegram: connection errors produce a safe delivery status', () => fixture(async (news) => {
  news.save({ token: '123:' + 'a'.repeat(35), secret: 'secret', chatId: -100123, topicId: 475 });
  const status = await news.checkDelivery(true);
  assert.equal(status.delivery.state, 'error');
  assert.ok(!JSON.stringify(status).includes('sensitive'));
}, { getWebhookInfo: () => { throw new Error('sensitive transport details'); } }));
