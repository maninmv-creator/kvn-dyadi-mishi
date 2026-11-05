// Запускается раньше кода кабинета: включает дизайн мини-аппа и передаёт вход из приложения.
(function () {
  var open = function (url) {
    if (typeof url !== 'string') return;
    if (window.__APP_OPEN__) window.__APP_OPEN__(url); else window.location.href = url;
  };
  var noop = function () {};
  var base = {
    platform: 'android', version: '8.0', initData: '', initDataUnsafe: {}, colorScheme: 'dark',
    themeParams: {}, isExpanded: true, isFullscreen: false,
    viewportHeight: window.innerHeight, viewportStableHeight: window.innerHeight,
    safeAreaInset: { top: 0, bottom: 0, left: 0, right: 0 },
    contentSafeAreaInset: { top: 0, bottom: 0, left: 0, right: 0 },
    openLink: open, openTelegramLink: open,
    showConfirm: function (text, cb) { var ok = window.confirm(text); if (cb) cb(ok); },
    showPopup: function (p, cb) { window.alert(p && p.message ? p.message : ''); if (cb) cb('ok'); },
    showAlert: function (text, cb) { window.alert(text); if (cb) cb(); },
    isVersionAtLeast: function () { return true; }
  };
  var button = new Proxy({}, { get: function () { return noop; } });
  var webApp = new Proxy(base, {
    get: function (t, k) {
      if (k in t) return t[k];
      if (k === 'BackButton' || k === 'MainButton' || k === 'SettingsButton' || k === 'HapticFeedback') return button;
      return typeof k === 'string' && /^[a-z]/.test(k) ? noop : undefined;
    }
  });
  // Страница сама загружает скрипт Telegram, и он заменил бы WebApp значением platform: unknown.
  // Тогда кабинет решил бы, что открыт в браузере, и показал классический дизайн.
  window.Telegram = {};
  Object.defineProperty(window.Telegram, 'WebApp', { get: function () { return webApp; }, set: noop, enumerable: true });
  var session = window.__APP_SESSION__;
  delete window.__APP_SESSION__;
  try {
    if (session && localStorage.getItem('stealthnet_client_token') !== session) {
      localStorage.removeItem('stealthnet_client_profile');
      localStorage.setItem('stealthnet_client_token', session);
    }
  } catch (e) { /* без хранилища кабинет покажет вход */ }
  // Keep the service's referral descriptions and personalized site/bot links.
  // Add an explicit share action alongside its existing copy and QR controls.
  var enhanceReferralLinks = function () {
    if (!/\/cabinet\/referral\/?$/.test(window.location.pathname)) return;
    document.querySelectorAll('.cabinet-share-link').forEach(function (row) {
      var input = row.querySelector('input');
      if (!input || row.querySelector('[data-kvn-share]')) return;
      var button = document.createElement('button');
      var existing = row.querySelector('button');
      if (existing) button.className = existing.className;
      button.type = 'button'; button.setAttribute('data-kvn-share', '');
      button.setAttribute('aria-label', 'Отправить реферальную ссылку');
      button.textContent = 'Отправить';
      button.style.width = 'auto'; button.style.padding = '0 12px';
      button.addEventListener('click', function () {
        if (/^https:\/\//.test(input.value)) open('https://t.me/share/url?url=' + encodeURIComponent(input.value));
      });
      input.parentElement.appendChild(button);
    });
  };
  new MutationObserver(enhanceReferralLinks).observe(document, { childList: true, subtree: true });
  document.addEventListener('DOMContentLoaded', enhanceReferralLinks);
})();
