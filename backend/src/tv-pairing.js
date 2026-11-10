'use strict';
const crypto = require('node:crypto');

const CODE = /^[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{8}$/;
const TTL = 5 * 60 * 1000;

function isBase64(value, min, max = min) {
  if (typeof value !== 'string' || value.length > Math.ceil(max * 4 / 3) || !/^[A-Za-z0-9_-]+$/.test(value)) return false;
  const bytes = Buffer.from(value, 'base64url');
  return bytes.length >= min && bytes.length <= max && bytes.toString('base64url') === value;
}

function createTvPairing() {
  const sessions = new Map();
  const response = (status, body = {}) => ({ status, body });
  const expired = () => response(404, { message: 'Код не найден или истёк. Получите новый код на телевизоре.' });
  const remove = (code, session) => {
    clearTimeout(session.timer);
    sessions.delete(code);
  };

  return function pair(method, route, body, receiver) {
    if (method === 'POST' && route === 'init') {
      const { code, sid, ya, token } = body ?? {};
      if (typeof code !== 'string' || !CODE.test(code) || !isBase64(sid, 16) || !isBase64(ya, 32) || !isBase64(token, 32)) {
        return response(400, { message: 'Некорректный запрос телевизора.' });
      }
      if (sessions.has(code)) return response(409, { message: 'Код занят.' });
      if (sessions.size >= 256) return response(429, { message: 'Слишком много подключений. Попробуйте позже.' });
      const session = { sid, ya, token, expiresAt: Date.now() + TTL, reads: 0, message: null };
      session.timer = setTimeout(() => remove(code, session), TTL).unref();
      sessions.set(code, session);
      return response(201, { expiresIn: TTL / 1000 });
    }

    const [code, operation, extra] = route.split('/');
    if (extra !== undefined || !CODE.test(code)) return expired();
    const session = sessions.get(code);
    if (!session) return expired();
    if (session.expiresAt <= Date.now()) {
      remove(code, session);
      return expired();
    }

    if (method === 'GET' && operation === undefined) {
      if (++session.reads > 5) {
        remove(code, session);
        return response(429, { message: 'Лимит попыток исчерпан. Получите новый код на телевизоре.' });
      }
      return response(200, { sid: session.sid, ya: session.ya });
    }
    if (method === 'POST' && operation === 'send') {
      const { yb, ct } = body ?? {};
      if (!isBase64(yb, 32) || !isBase64(ct, 29, 4096)) return response(400, { message: 'Некорректные данные передачи.' });
      if (session.message) return response(409, { message: 'Подписка по этому коду уже отправлена.' });
      session.message = { yb, ct };
      return response(200, { ok: true });
    }
    if (method === 'GET' && operation === 'result') {
      if (typeof receiver !== 'string' || !isBase64(receiver, 32) ||
          !crypto.timingSafeEqual(Buffer.from(receiver), Buffer.from(session.token))) return expired();
      if (!session.message) return response(200, { pending: true });
      remove(code, session);
      return response(200, session.message);
    }
    return expired();
  };
}

module.exports = { createTvPairing };
