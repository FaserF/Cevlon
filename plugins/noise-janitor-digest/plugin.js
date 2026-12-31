// SPDX-License-Identifier: GPL-3.0-only
// Built-in autonomous_assistant plugin: Noise Janitor & Digest (schema v2.0)

var PROTECTED_CATEGORY_RE = /^(call|alarm|msg|security|navigation|transport)$/;
var PROMO_NOISE_RE = /\b(sale|discount|promo|promotion|deal|offer|newsletter|digest|marketing|coupon|voucher|rabatt|angebot|werbung|gutschein|neuigkeit)\b/i;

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

function _isProtected(ctx) {
  if (!ctx) return false;
  if (ctx.is_urgent === true || ctx.is_otp === true || ctx.is_priority_contact === true) return true;
  var cat = ctx.category ? String(ctx.category).toLowerCase() : '';
  return PROTECTED_CATEGORY_RE.test(cat);
}

function onNotificationTriage(ctx) {
  var opts = _opts(ctx);
  if (!_optBool(opts, 'enabled', false)) {
    return { action: 'pass', handled: false, reason: 'disabled' };
  }
  if (_isProtected(ctx)) {
    return { action: 'pass', handled: false, reason: 'protected_channel' };
  }

  var rule = (ctx && ctx.learned_rule) ? ctx.learned_rule : {};
  if (rule.allow_listed === true) {
    return { action: 'pass', handled: false, reason: 'allow_listed' };
  }

  var softDays = _optInt(opts, 'soft_dismiss_days', 7, 1);
  var minDismiss = _optInt(opts, 'min_dismiss_count', 3, 1);
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var dismissCount = (typeof rule.dismiss_count === 'number') ? rule.dismiss_count : 0;
  var content = ((ctx && ctx.title) ? String(ctx.title) : '') + ' ' + ((ctx && ctx.body) ? String(ctx.body) : '');
  var looksPromotional = PROMO_NOISE_RE.test(content);
  var activeRule = rule.soft_dismissed === true && (!rule.expires_at_ms || nowMs < rule.expires_at_ms);

  if (activeRule || dismissCount >= minDismiss || (looksPromotional && dismissCount >= Math.max(1, minDismiss - 1))) {
    var expiresAtMs = nowMs + (softDays * 24 * 60 * 60 * 1000);
    return {
      action: 'soft_dismiss',
      handled: true,
      hard_block: false,
      bucket: 'dismissed_7d',
      status_label: 'Dismissed ' + softDays + 'd',
      ttl_days: softDays,
      expires_at_ms: expiresAtMs,
      route_to_digest: _optBool(opts, 'digest_enabled', true),
      allow_next_time_prompt: _optBool(opts, 'reflex_prompt_enabled', true),
      reflex_prompt_label: 'Allow next time?',
      confidence: activeRule ? 0.94 : 0.82
    };
  }

  return { action: 'pass', handled: false, reason: 'below_noise_threshold' };
}

function onAssistantJob(job, ctx) {
  var kind = (job && job.kind) ? String(job.kind) : '';
  var opts = _opts(ctx);
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
  var softDays = _optInt(opts, 'soft_dismiss_days', 7, 1);

  if (kind === 'build_digest') {
    if (!_optBool(opts, 'digest_enabled', true)) {
      return { ok: true, job: kind, digest_enabled: false, groups: [], total_items: 0 };
    }
    var items = (job && Array.isArray(job.items)) ? job.items : [];
    var grouped = {};
    var i;
    for (i = 0; i < items.length; i++) {
      var item = items[i] || {};
      var pkg = item.package_name ? String(item.package_name) : 'unknown';
      if (!grouped[pkg]) {
        grouped[pkg] = { package_name: pkg, count: 0, latest_title: '', status_label: 'Dismissed ' + softDays + 'd' };
      }
      grouped[pkg].count += 1;
      if (item.title) grouped[pkg].latest_title = String(item.title);
    }
    var groups = Object.keys(grouped).sort().map(function (k) { return grouped[k]; });
    return {
      ok: true,
      job: kind,
      digest_enabled: true,
      bucket: 'dismissed_7d',
      total_items: items.length,
      groups: groups,
      generated_at_ms: nowMs
    };
  }

  if (kind === 'prune_expired') {
    var records = (job && Array.isArray(job.records)) ? job.records : [];
    var expiredIds = [];
    var j;
    for (j = 0; j < records.length; j++) {
      var rec = records[j] || {};
      if (typeof rec.expires_at_ms === 'number' && nowMs >= rec.expires_at_ms) {
        expiredIds.push(rec.id ? String(rec.id) : String(j));
      }
    }
    return { ok: true, job: kind, expired_ids: expiredIds, pruned_count: expiredIds.length };
  }

  if (kind === 'list_reflex_prompts') {
    var candidates = (job && Array.isArray(job.rules)) ? job.rules : [];
    var prompts = candidates
      .filter(function (r) { return r && r.soft_dismissed === true && r.allow_listed !== true; })
      .map(function (r) {
        return {
          package_name: r.package_name ? String(r.package_name) : '',
          channel_id: r.channel_id ? String(r.channel_id) : null,
          prompt: 'Allow next time?'
        };
      });
    return { ok: true, job: kind, prompts: prompts };
  }

  return { ok: false, error: 'Unsupported assistant job: ' + kind };
}

function onReflexFeedback(feedback, ctx) {
  var decision = (feedback && feedback.decision) ? String(feedback.decision) : '';
  var pkg = (feedback && feedback.package_name) ? String(feedback.package_name) : '';
  var channel = (feedback && feedback.channel_id) ? String(feedback.channel_id) : null;
  var opts = _opts(ctx);
  var softDays = _optInt(opts, 'soft_dismiss_days', 7, 1);
  var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();

  if (decision === 'allow_next_time' || decision === 'allow_source') {
    return {
      ok: true,
      storage: 'pg18',
      action: 'upsert_rule',
      rule: {
        package_name: pkg,
        channel_id: channel,
        allow_listed: true,
        soft_dismissed: false,
        dismiss_count: 0,
        expires_at_ms: null
      }
    };
  }
  if (decision === 'keep_dismissed_7d' || decision === 'soft_dismiss') {
    return {
      ok: true,
      storage: 'pg18',
      action: 'upsert_rule',
      rule: {
        package_name: pkg,
        channel_id: channel,
        allow_listed: false,
        soft_dismissed: true,
        status_label: 'Dismissed ' + softDays + 'd',
        expires_at_ms: nowMs + (softDays * 24 * 60 * 60 * 1000)
      }
    };
  }
  if (decision === 'restore_once') {
    return {
      ok: true,
      storage: 'pg18',
      action: 'restore_notification',
      package_name: pkg,
      channel_id: channel
    };
  }
  if (decision === 'reset_rule') {
    return {
      ok: true,
      storage: 'pg18',
      action: 'clear_rule',
      package_name: pkg,
      channel_id: channel
    };
  }
  return { ok: false, error: 'Unsupported reflex feedback: ' + decision };
}
