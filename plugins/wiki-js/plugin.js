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
        console.debug('[wiki-js] storage.get failed for ' + key, err);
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

function _runSearch(query, payload, ctx) {
  if (!_optBool(ctx, payload, 'enabled', true)) {
    return { ok: false, service: 'wiki-js', status: 'disabled', configured: false, query: String(query || ''), results: [] };
  }
  var base = _baseUrl(ctx, payload);
  if (!base) {
    return { ok: false, service: 'wiki-js', status: 'unconfigured', configured: false, query: String(query || ''), results: [] };
  }
  if (typeof http === 'undefined' || !http || typeof http.fetch !== 'function') {
    return { ok: false, service: 'wiki-js', status: 'unavailable', configured: true, query: String(query || ''), error: 'http.fetch unavailable', results: [] };
  }

  var q = String(query || '').trim();
  var headers = { 'Content-Type': 'application/json', Accept: 'application/json' };
  var apiKey = _secret(ctx, payload, 'api_key');
  if (apiKey) headers.Authorization = 'Bearer ' + apiKey;

  var gqlBody = JSON.stringify({
    query: 'query ($query: String!) { pages { search(query: $query) { results { id title description path locale } totalHits } } }',
    variables: { query: q }
  });

  try {
    var resp = http.fetch(base + '/graphql', JSON.stringify({ method: 'POST', headers: headers, body: gqlBody }));
    var status = Number(resp && (resp.statusCode || resp.status) || 0);
    if (status < 200 || status >= 300) {
      return { ok: false, service: 'wiki-js', configured: true, status: 'error', statusCode: status, query: q, results: [] };
    }
    var parsed = JSON.parse(String(resp.body || '{}'));
    if (Array.isArray(parsed && parsed.errors) && parsed.errors.length > 0) {
      var gqlErr = (parsed.errors[0] && parsed.errors[0].message) ? String(parsed.errors[0].message) : 'GraphQL error';
      return { ok: false, service: 'wiki-js', configured: true, status: 'error', query: q, error: gqlErr, results: [] };
    }
    var searchData = (parsed && parsed.data && parsed.data.pages && parsed.data.pages.search) || {};
    var rawResults = Array.isArray(searchData.results) ? searchData.results : [];
    var mapped = rawResults.map(function (r) {
      return {
        id: String(r.id || r.path || ''),
        title: String(r.title || ''),
        description: String(r.description || ''),
        path: String(r.path || ''),
        locale: String(r.locale || ''),
        source: 'wiki-js',
        type: 'page'
      };
    });
    return {
      ok: true,
      service: 'wiki-js',
      configured: true,
      status: 'ok',
      query: q,
      totalHits: Number(searchData.totalHits || mapped.length),
      results: mapped
    };
  } catch (err) {
    return { ok: false, service: 'wiki-js', configured: true, status: 'error', query: q, error: String(err && err.message || err), results: [] };
  }
}

function onConnectorCards(ctx) {
  if (!_optBool(ctx, null, 'enabled', true)) return [];
  var base = _baseUrl(ctx, null);
  if (!base) {
    return [{ id: 'wiki-js-overview', title: 'Wiki.js', status: 'unconfigured', configured: false, summary: 'Configure Wiki.js base_url for GraphQL search.', actions: [{ id: 'search', label: 'Test Search' }] }];
  }
  return [{ id: 'wiki-js-overview', title: 'Wiki.js', status: 'configured', configured: true, summary: 'GraphQL knowledge-base search and recent pages.', actions: [{ id: 'search', label: 'Test Search' }] }];
}

function onSearch(query, ctx) {
  var res = _runSearch(query, null, ctx);
  return res.ok ? res.results : [];
}

function onAction(actionId, payload, ctx) {
  if (String(actionId) === 'search') {
    return _runSearch((payload || {}).query || '', payload, ctx);
  }
  return { ok: false, error: 'Unsupported action: ' + String(actionId) };
}
