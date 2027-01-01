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
        console.debug('[calendar-sync] storage.get failed for ' + key, err);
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

function _optInt(ctx, payload, key, fallback, min, max) {
  var v = parseInt(String(_opt(ctx, payload, key, fallback)), 10);
  if (isNaN(v)) v = fallback;
  if (typeof min === 'number' && v < min) v = min;
  if (typeof max === 'number' && v > max) v = max;
  return v;
}

function _optUrl(ctx, payload, key) {
  var s = String(_opt(ctx, payload, key, '') || '').trim();
  return /^https?:\/\//i.test(s) ? s : '';
}

function _secret(ctx, payload, key) {
  if (ctx && ctx.secrets && ctx.secrets[key] !== undefined && ctx.secrets[key] !== null && String(ctx.secrets[key]).trim() !== '') {
    return String(ctx.secrets[key]).trim();
  }
  return String(_opt(ctx, payload, key, '') || '').trim();
}

function _icsUnfold(text) {
  return String(text || '').replace(/\r?\n[ \t]/g, '');
}

function _icsUnescape(val) {
  return String(val || '').replace(/\\n/gi, '\n').replace(/\\,/g, ',').replace(/\\;/g, ';').replace(/\\\\/g, '\\').trim();
}

function _parseIcsDateMs(raw) {
  var s = String(raw || '').trim();
  var m = s.match(/^(\d{4})(\d{2})(\d{2})(?:T(\d{2})(\d{2})(\d{2})(Z)?)?/);
  if (!m) return null;
  var y = parseInt(m[1], 10);
  var mo = parseInt(m[2], 10) - 1;
  var d = parseInt(m[3], 10);
  var hh = m[4] ? parseInt(m[4], 10) : 0;
  var mm = m[5] ? parseInt(m[5], 10) : 0;
  var ss = m[6] ? parseInt(m[6], 10) : 0;
  return m[7] === 'Z' ? Date.UTC(y, mo, d, hh, mm, ss) : new Date(y, mo, d, hh, mm, ss).getTime();
}

function _parseIcsEvents(icsText, lookaheadDays) {
  var unfolded = _icsUnfold(icsText);
  var blocks = unfolded.split(/BEGIN:VEVENT/i);
  var nowMs = Date.now();
  var maxMs = lookaheadDays > 0 ? nowMs + lookaheadDays * 86400000 : 0;
  var events = [];

  for (var i = 1; i < blocks.length; i++) {
    var endIdx = blocks[i].search(/END:VEVENT/i);
    var body = endIdx >= 0 ? blocks[i].slice(0, endIdx) : blocks[i];
    var lines = body.split(/\r?\n/);
    var ev = { uid: '', summary: '', start: '', end: '', location: '', start_ms: null };

    for (var j = 0; j < lines.length; j++) {
      var line = lines[j].trim();
      if (!line) continue;
      var colon = line.indexOf(':');
      if (colon <= 0) continue;
      var key = line.slice(0, colon).split(';')[0].toUpperCase();
      var val = line.slice(colon + 1);
      if (key === 'UID') ev.uid = _icsUnescape(val);
      else if (key === 'SUMMARY') ev.summary = _icsUnescape(val);
      else if (key === 'DTSTART') { ev.start = val.trim(); ev.start_ms = _parseIcsDateMs(val); }
      else if (key === 'DTEND') ev.end = val.trim();
      else if (key === 'LOCATION') ev.location = _icsUnescape(val);
    }

    if (!ev.summary && !ev.uid) continue;
    if (ev.start_ms !== null && maxMs > 0 && (ev.start_ms < nowMs - 86400000 || ev.start_ms > maxMs)) continue;
    events.push(ev);
  }

  events.sort(function (a, b) {
    if (a.start_ms !== null && b.start_ms !== null) return a.start_ms - b.start_ms;
    return String(a.start).localeCompare(String(b.start));
  });
  return events;
}

function onConnectorCards(ctx) {
  if (!_optBool(ctx, null, 'enabled', true)) return [];
  var icsUrl = _optUrl(ctx, null, 'ics_url');
  if (!icsUrl) {
    return [{ id: 'calendar-upcoming', title: 'Calendar Sync', status: 'unconfigured', configured: false, summary: 'Configure an ICS/CalDAV URL to load upcoming events.', actions: [{ id: 'refresh', label: 'Refresh Events' }] }];
  }
  return [{ id: 'calendar-upcoming', title: 'Calendar Sync', status: 'configured', configured: true, summary: 'Upcoming CalDAV/ICS events overview.', actions: [{ id: 'refresh', label: 'Refresh Events' }] }];
}

function onAction(actionId, payload, ctx) {
  if (String(actionId) !== 'refresh') {
    return { ok: false, error: 'Unsupported action: ' + String(actionId) };
  }
  if (!_optBool(ctx, payload, 'enabled', true)) {
    return { ok: false, service: 'calendar-sync', status: 'disabled', configured: false, events: [] };
  }
  var icsUrl = _optUrl(ctx, payload, 'ics_url');
  if (!icsUrl) {
    return { ok: false, service: 'calendar-sync', status: 'unconfigured', configured: false, events: [] };
  }
  if (typeof http === 'undefined' || !http || typeof http.fetch !== 'function') {
    return { ok: false, service: 'calendar-sync', status: 'unavailable', configured: true, error: 'http.fetch unavailable', events: [] };
  }
  var lookahead = _optInt(ctx, payload, 'lookahead_days', 7, 1, 90);
  var token = _secret(ctx, payload, 'caldav_token');
  var headers = { Accept: 'text/calendar, text/plain;q=0.9, */*;q=0.8' };
  if (token) headers.Authorization = 'Bearer ' + token;

  try {
    var resp = http.fetch(icsUrl, JSON.stringify({ method: 'GET', headers: headers }));
    var status = Number(resp && (resp.statusCode || resp.status) || 0);
    if (status < 200 || status >= 300) {
      return { ok: false, service: 'calendar-sync', configured: true, status: 'error', statusCode: status, events: [] };
    }
    var events = _parseIcsEvents(resp.body || '', lookahead);
    return { ok: true, service: 'calendar-sync', configured: true, status: 'ok', count: events.length, events: events };
  } catch (err) {
    return { ok: false, service: 'calendar-sync', configured: true, status: 'error', error: String(err && err.message || err), events: [] };
  }
}
