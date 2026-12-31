// SPDX-License-Identifier: GPL-3.0-only
// Built-in notification_source plugin: Wellbeing & Eye Care Reminders (schema v2.0)

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _optBool(opts, key, fallback) {
  var v = opts[key];
  if (typeof v === 'boolean') return v;
  if (typeof v === 'number') return v !== 0;
  if (typeof v === 'string') {
    var low = v.trim().toLowerCase();
    if (low === 'true' || low === '1' || low === 'yes' || low === 'on') return true;
    if (low === 'false' || low === '0' || low === 'no' || low === 'off') return false;
  }
  return fallback;
}

function _optInt(opts, key, fallback, minVal) {
  var v = opts[key];
  var n = (typeof v === 'number' && !isNaN(v)) ? Math.floor(v) : parseInt(String(v === undefined || v === null ? '' : v).trim(), 10);
  if (isNaN(n)) n = fallback;
  if (typeof minVal === 'number' && n < minVal) n = minVal;
  return n;
}

function _asArray(val) {
  return Array.isArray(val) ? val : [];
}

function _formatDurationMinutes(minutes) {
  var safe = Math.max(0, Math.floor(Number(minutes) || 0));
  if (safe < 60) return safe + ' min';
  var hours = Math.floor(safe / 60);
  var rem = safe % 60;
  if (rem === 0) return hours === 1 ? '1 hr' : hours + ' hrs';
  return hours + 'h ' + rem + 'm';
}

function onNotificationSourcePoll(ctx) {
  var opts = _opts(ctx);
  if (!_optBool(opts, 'enabled', false)) {
    return { ok: true, source: 'wellbeing', items: [], skipped: 0, reason: 'disabled' };
  }
  var events = _asArray(ctx && ctx.events);
  var includeScreen = _optBool(opts, 'include_screen_time', true);
  var includeBreaks = _optBool(opts, 'include_break_reminders', true);
  var includeBedtime = _optBool(opts, 'include_bedtime_cues', true);
  var snoozeMins = _optInt(opts, 'quiet_snooze_minutes', 15, 1);
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var items = [];
  var skipped = 0;

  for (var i = 0; i < events.length; i++) {
    var ev = events[i];
    if (!ev || typeof ev !== 'object') { skipped++; continue; }
    var kind = String(ev.kind || ev.category || 'break').trim().toLowerCase();
    if (kind === 'screen_time' && !includeScreen) { skipped++; continue; }
    if ((kind === 'break' || kind === 'eye_care' || kind === 'hydration') && !includeBreaks) { skipped++; continue; }
    if ((kind === 'bedtime' || kind === 'wind_down') && !includeBedtime) { skipped++; continue; }

    var osKey = String(ev.id || ev.os_key || ('wb_' + i));
    items.push({
      schema_version: '2.0',
      id: 'wb_' + osKey,
      source: 'wellbeing',
      device_id: (ctx && ctx.device_id) ? String(ctx.device_id) : 'launcher',
      os_key: osKey,
      origin_os_keys: { wellbeing: osKey },
      package_name: 'de.faserf.wellbeing',
      app_name: 'Eye Care & Wellbeing',
      title: String(ev.title || 'Wellbeing Reminder').trim(),
      body: String(ev.body || ev.message || '').trim(),
      category: 'reminder',
      sub_category: kind,
      priority: kind === 'bedtime' ? 3 : 2,
      can_reply: false,
      actions: [
        { id: 'start_break', label: 'Start Break', type: 'action', requires_input: false },
        { id: 'snooze', label: 'Snooze ' + _formatDurationMinutes(snoozeMins), type: 'action', requires_input: false },
        { id: 'acknowledge', label: 'Got it', type: 'action', requires_input: false }
      ],
      timestamp_ms: (typeof ev.timestamp_ms === 'number') ? ev.timestamp_ms : nowMs
    });
  }

  return {
    ok: true,
    source: 'wellbeing',
    items: items,
    skipped: skipped,
    cursor: (ctx && ctx.cursor) ? String(ctx.cursor) : String(nowMs)
  };
}

function onNotificationSourceAct(action, ctx) {
  var opts = _opts(ctx);
  if (!_optBool(opts, 'enabled', false)) {
    return { ok: false, source: 'wellbeing', error: 'disabled' };
  }
  var act = action && typeof action === 'object' ? action : {};
  var actionId = String(act.action_id || act.id || '');
  var osKey = String(act.os_key || act.item_id || '');
  if (!actionId || !osKey) {
    return { ok: false, source: 'wellbeing', error: 'missing_action_or_target' };
  }
  var snoozeMins = _optInt(opts, 'quiet_snooze_minutes', 15, 1);
  return {
    ok: true,
    source: 'wellbeing',
    item_id: String(act.item_id || ('wb_' + osKey)),
    os_key: osKey,
    action_id: actionId,
    snooze_minutes: (actionId === 'snooze') ? snoozeMins : null,
    dispatch: 'wellbeing_reminder_action'
  };
}

function onNotificationSourceDismiss(item) {
  var target = item && typeof item === 'object' ? item : {};
  var osKey = String(target.os_key || target.id || '');
  if (!osKey) {
    return { ok: false, source: 'wellbeing', error: 'missing_target' };
  }
  return {
    ok: true,
    source: 'wellbeing',
    item_id: String(target.id || ('wb_' + osKey)),
    os_key: osKey,
    soft_dismiss: true,
    broadcast_dismiss: true,
    dispatch: 'wellbeing_dismiss'
  };
}
