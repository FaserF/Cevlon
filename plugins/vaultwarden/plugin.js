// SPDX-License-Identifier: GPL-3.0-only
function _opt(ctx, payload, key, fallback) {
  if (typeof options !== 'undefined' && options && typeof options.get === 'function') {
    var fromHost = options.get(ctx, key, undefined);
    if (fromHost !== undefined) return fromHost;
    var fromPayload = options.get(payload, key, undefined);
    if (fromPayload !== undefined) return fromPayload;
  }
  if (ctx && ctx.options && ctx.options[key] !== undefined && ctx.options[key] !== null && String(ctx.options[key]).trim() !== '') {
    return ctx.options[key];
  }
  if (payload && payload.options && payload.options[key] !== undefined && payload.options[key] !== null && String(payload.options[key]).trim() !== '') {
    return payload.options[key];
  }
  if (payload && payload[key] !== undefined && payload[key] !== null && String(payload[key]).trim() !== '') {
    return payload[key];
  }
  if (typeof storage !== 'undefined' && storage && typeof storage.get === 'function') {
    try {
      var saved = storage.get(key);
      if (saved !== undefined && saved !== null && String(saved).trim() !== '') return saved;
    } catch (err) {
      if (typeof console !== 'undefined' && console && typeof console.debug === 'function') {
        console.debug('[vaultwarden] storage.get failed for ' + key, err);
      }
    }
  }
  return fallback;
}

function _optBool(ctx, payload, key, fallback) {
  var v = _opt(ctx, payload, key, fallback);
  if (typeof v === 'boolean') return v;
  if (typeof v === 'number') return v !== 0;
  var s = String(v).trim().toLowerCase();
  if (s === 'true' || s === '1' || s === 'yes' || s === 'on') return true;
  if (s === 'false' || s === '0' || s === 'no' || s === 'off') return false;
  return fallback;
}

function _baseUrl(ctx, payload) {
  var s = String(_opt(ctx, payload, 'base_url', '') || '').trim().replace(/\/+$/, '');
  return /^https?:\/\//i.test(s) ? s : '';
}

function _parseJson(raw) {
  try { return JSON.parse(String(raw || '{}')); } catch (_e) { return null; }
}

function onConnectorCards(ctx) {
  if (!_optBool(ctx, null, 'enabled', true)) return [];
  var base = _baseUrl(ctx, null);
  if (!base) {
    return [{ id: 'vaultwarden-health', title: 'Vaultwarden', status: 'unconfigured', configured: false, summary: 'Configure Vaultwarden base_url to check /alive health.', actions: [{ id: 'alive', label: 'Check /alive' }] }];
  }
  return [{ id: 'vaultwarden-health', title: 'Vaultwarden', status: 'configured', configured: true, summary: 'Instance /alive health (zero vault secret access).', actions: [{ id: 'alive', label: 'Check /alive' }] }];
}

function onAction(actionId, payload, ctx) {
  if (String(actionId) !== 'alive') {
    return { ok: false, error: 'Unsupported action: ' + String(actionId) };
  }
  if (!_optBool(ctx, payload, 'enabled', true)) {
    return { ok: false, service: 'vaultwarden', status: 'disabled', configured: false, alive: false };
  }
  var base = _baseUrl(ctx, payload);
  if (!base) {
    return { ok: false, service: 'vaultwarden', status: 'unconfigured', configured: false, alive: false };
  }
  if (typeof http === 'undefined' || !http || typeof http.fetch !== 'function') {
    return { ok: false, service: 'vaultwarden', status: 'unavailable', configured: true, alive: false, error: 'http.fetch unavailable' };
  }

  try {
    var aliveResp = http.fetch(base + '/alive', JSON.stringify({ method: 'GET' }));
    var aliveCode = Number(aliveResp && (aliveResp.statusCode || aliveResp.status) || 0);
    var isAlive = aliveCode >= 200 && aliveCode < 300;

    var cfgResp = http.fetch(base + '/api/config', JSON.stringify({ method: 'GET', headers: { Accept: 'application/json' } }));
    var cfgCode = Number(cfgResp && (cfgResp.statusCode || cfgResp.status) || 0);
    var cfg = (cfgCode >= 200 && cfgCode < 300) ? _parseJson(cfgResp && cfgResp.body) : null;

    return {
      ok: isAlive,
      service: 'vaultwarden',
      configured: true,
      status: isAlive ? 'online' : 'error',
      alive: isAlive,
      statusCode: aliveCode,
      configStatusCode: cfgCode,
      version: (cfg && cfg.version) || '',
      server: (cfg && cfg.server) || null
    };
  } catch (err) {
    return { ok: false, service: 'vaultwarden', configured: true, status: 'error', alive: false, error: String(err && err.message || err) };
  }
}
