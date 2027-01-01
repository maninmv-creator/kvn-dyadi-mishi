// Сборка итогового конфига Xray. Логика намеренно совпадает с XrayConfigBuilder.kt:
// соответствие проверяют общие тесты по файлам в shared/fixtures.
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.XrayBuilder = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  const TAGS = { proxy: 'proxy', direct: 'direct', block: 'block' };

  function isObject(v) { return v !== null && typeof v === 'object' && !Array.isArray(v); }

  function deepMerge(base, overlay) {
    const out = { ...base };
    for (const [k, v] of Object.entries(overlay)) {
      out[k] = isObject(v) && isObject(out[k]) ? deepMerge(out[k], v) : v;
    }
    return out;
  }

  function ruleToXray(rule) {
    const out = { type: 'field' };
    switch (rule.type) {
      case 'domain': out.domain = rule.values.map((v) => (/^(domain|full|keyword|regexp):/.test(v) ? v : `domain:${v}`)); break;
      case 'geosite': out.domain = rule.values.map((v) => `geosite:${v}`); break;
      case 'ip': out.ip = rule.values.slice(); break;
      case 'geoip': out.ip = rule.values.map((v) => `geoip:${v}`); break;
      case 'port': out.port = rule.values.join(','); break;
      case 'protocol': out.protocol = rule.values.slice(); break;
      default: throw new Error(`Неизвестный тип правила: ${rule.type}`);
    }
    out.outboundTag = TAGS[rule.action];
    return out;
  }

  function flatOutbound(outbound) {
    const protocol = String(outbound.protocol || '').toLowerCase();
    const settings = isObject(outbound.settings) ? outbound.settings : {};
    let flat = null;
    if ((protocol === 'vless' || protocol === 'vmess') && Array.isArray(settings.vnext) && settings.vnext.length) {
      const server = settings.vnext[0] || {};
      const user = Array.isArray(server.users) && server.users.length ? server.users[0] : null;
      if (user) {
        flat = {};
        if (server.address !== undefined) flat.address = server.address;
        if (server.port !== undefined) flat.port = server.port;
        if (user.id !== undefined) flat.id = user.id;
        if (protocol === 'vless') {
          flat.encryption = user.encryption || 'none';
          if (user.flow) flat.flow = user.flow;
        } else {
          flat.security = user.security || 'auto';
        }
      }
    } else if (['trojan', 'shadowsocks', 'socks', 'http'].includes(protocol) &&
               Array.isArray(settings.servers) && settings.servers.length) {
      const server = settings.servers[0] || {};
      flat = {};
      if (server.address !== undefined) flat.address = server.address;
      if (server.port !== undefined) flat.port = server.port;
      if (protocol === 'trojan' || protocol === 'shadowsocks') {
        if (server.method !== undefined) flat.method = server.method;
        if (server.password !== undefined) flat.password = server.password;
      } else {
        const account = Array.isArray(server.users) && server.users.length ? server.users[0] : {};
        const user = account.user !== undefined ? account.user : server.user;
        const pass = account.pass !== undefined ? account.pass : server.pass;
        if (user !== undefined) flat.user = user;
        if (pass !== undefined) flat.pass = pass;
      }
    }
    return flat ? { ...outbound, settings: flat } : outbound;
  }

  function buildXrayConfig(config, proxyOutbound) {
    const x = config.xray;
    const r = config.routing;
    const proxy = JSON.parse(JSON.stringify(proxyOutbound));
    proxy.tag = 'proxy';

    const hasFlow = Boolean(
      proxy.settings && proxy.settings.vnext && proxy.settings.vnext[0] &&
      proxy.settings.vnext[0].users && proxy.settings.vnext[0].users[0] && proxy.settings.vnext[0].users[0].flow
    ) || Boolean(proxy.settings && proxy.settings.flow);
    if (x.mux.enabled && !hasFlow) proxy.mux = { enabled: true, concurrency: x.mux.concurrency };

    const outbounds = [
      proxy,
      { tag: 'direct', protocol: 'freedom', settings: {} },
      { tag: 'block', protocol: 'blackhole', settings: {} },
      { tag: 'dns-out', protocol: 'dns', settings: {} },
    ];
    if (x.fragment.enabled) {
      outbounds.push({
        tag: 'fragment',
        protocol: 'freedom',
        settings: { fragment: { packets: x.fragment.packets, length: x.fragment.length, interval: x.fragment.interval } },
      });
      proxy.streamSettings = proxy.streamSettings || {};
      proxy.streamSettings.sockopt = { ...(proxy.streamSettings.sockopt || {}), dialerProxy: 'fragment' };
    }

    const rules = [{ type: 'field', inboundTag: ['tun'], port: '53', outboundTag: 'dns-out' }];
    for (const rule of r.rules) if (rule.enabled) rules.push(ruleToXray(rule));
    if (r.defaultAction !== 'proxy') {
      rules.push({ type: 'field', network: 'tcp,udp', outboundTag: TAGS[r.defaultAction] });
    }

    const result = {
      log: { loglevel: x.logLevel },
      dns: { servers: x.dns.servers.slice(), queryStrategy: x.dns.queryStrategy },
      inbounds: [{
        tag: 'tun',
        protocol: 'tun',
        settings: { name: 'xray0', mtu: x.tunMtu },
        sniffing: { enabled: x.sniffing.enabled, destOverride: x.sniffing.destOverride.slice(), routeOnly: x.sniffing.routeOnly },
      }],
      outbounds,
      routing: { domainStrategy: r.domainStrategy, rules },
    };
    const merged = deepMerge(result, x.advancedOverlay || {});
    merged.outbounds = (merged.outbounds || []).map(flatOutbound);
    return merged;
  }

  return { buildXrayConfig, deepMerge };
});
