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
        console.debug('[nextcloud] storage.get failed for ' + key, err);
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

function _secret(ctx, payload, key) {
  if (ctx && ctx.secrets && ctx.secrets[key] !== undefined && ctx.secrets[key] !== null && String(ctx.secrets[key]).trim() !== '') {
    return String(ctx.secrets[key]).trim();
  }
  return String(_opt(ctx, payload, key, '') || '').trim();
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
    return [{ id: 'nextcloud-health', title: 'Nextcloud', status: 'unconfigured', configured: false, summary: 'Configure Nextcloud base_url to check OCS status.', actions: [{ id: 'status', label: 'Check OCS Status' }] }];
  }
  return [{ id: 'nextcloud-health', title: 'Nextcloud', status: 'configured', configured: true, summary: 'OCS status and server capabilities.', actions: [{ id: 'status', label: 'Check OCS Status' }] }];
}

function onAction(actionId, payload, ctx) {
  if (String(actionId) !== 'status') {
    return { ok: false, error: 'Unsupported action: ' + String(actionId) };
  }
  if (!_optBool(ctx, payload, 'enabled', true)) {
    return { ok: false, service: 'nextcloud', status: 'disabled', configured: false };
  }
  var base = _baseUrl(ctx, payload);
  if (!base) {
    return { ok: false, service: 'nextcloud', status: 'unconfigured', configured: false };
  }
  if (typeof http === 'undefined' || !http || typeof http.fetch !== 'function') {
    return { ok: false, service: 'nextcloud', status: 'unavailable', configured: true, error: 'http.fetch unavailable' };
  }

  var ocsHeaders = { 'OCS-APIRequest': 'true', Accept: 'application/json' };
  var token = _secret(ctx, payload, 'app_password');
  if (token) ocsHeaders.Authorization = 'Bearer ' + token;

  try {
    var statusResp = http.fetch(base + '/status.php', JSON.stringify({ method: 'GET', headers: { Accept: 'application/json' } }));
    var statusCode = Number(statusResp && (statusResp.statusCode || statusResp.status) || 0);
    var statusJson = _parseJson(statusResp && statusResp.body);
    if (statusCode < 200 || statusCode >= 300 || !statusJson) {
      return { ok: false, service: 'nextcloud', configured: true, status: 'error', statusCode: statusCode };
    }

    var ocsResp = http.fetch(
      base + '/ocs/v2.php/cloud/capabilities?format=json',
      JSON.stringify({ method: 'GET', headers: ocsHeaders })
    );
    var ocsCode = Number(ocsResp && (ocsResp.statusCode || ocsResp.status) || 0);
    var ocsJson = (ocsCode >= 200 && ocsCode < 300) ? _parseJson(ocsResp && ocsResp.body) : null;
    var capabilities = (ocsJson && ocsJson.ocs && ocsJson.ocs.data && ocsJson.ocs.data.capabilities) || null;

    return {
      ok: true,
      service: 'nextcloud',
      configured: true,
      status: statusJson.maintenance ? 'maintenance' : 'online',
      installed: Boolean(statusJson.installed),
      maintenance: Boolean(statusJson.maintenance),
      version: statusJson.versionstring || statusJson.version || '',
      productname: statusJson.productname || 'Nextcloud',
      ocsStatusCode: ocsCode,
      capabilities: capabilities
    };
  } catch (err) {
    return { ok: false, service: 'nextcloud', configured: true, status: 'error', error: String(err && err.message || err) };
  }
}
