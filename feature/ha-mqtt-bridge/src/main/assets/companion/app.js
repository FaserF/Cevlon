(() => {
  const $ = (s) => document.querySelector(s);
  const $$ = (s) => Array.from(document.querySelectorAll(s));
  const mk = (tag, attrs = {}, ...children) => {
    const node = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (v === undefined || v === null || v === false) continue;
      if (k === 'className') node.className = v;
      else if (k === 'onclick') node.onclick = v;
      else if (k === 'selected') node.selected = Boolean(v);
      else node.setAttribute(k, String(v));
    }
    for (const c of children) {
      if (c !== null && c !== undefined && c !== false) node.append(typeof c === 'string' ? c : c);
    }
    return node;
  };
  const renderList = (sel, items, emptyText) => {
    const host = $(sel);
    if (!host) return;
    host.replaceChildren(...(items.length ? items : [mk('div', { className: 'muted' }, emptyText)]));
  };
  let token = localStorage.getItem('tv_companion_token') || '';
  let ws = null;
  let wsRetryMs = 2500;
  let wsRetryTimer = null;
  let curDir = 'Download';
  let dnsOn = false;

  const api = async (path, opts = {}) => {
    const headers = Object.assign({ 'Authorization': `Bearer ${token}` }, opts.headers || {});
    if (opts.json) {
      headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(opts.json);
    }
    const r = await fetch(path, Object.assign({}, opts, { headers }));
    if (r.status === 401) { token = ''; localStorage.removeItem('tv_companion_token'); showPair(); throw new Error('Unauthorized'); }
    return r.json();
  };

  const showPair = (msg) => {
    $('#pair-overlay').classList.remove('hidden');
    if (msg) $('#pair-status').textContent = msg;
  };
  const hidePair = () => $('#pair-overlay').classList.add('hidden');
  const notifyError = (label, err) => {
    const el = $('#conn-label');
    if (el) el.textContent = `${label}: ${err?.message || 'request failed'}`;
  };
  document.addEventListener('keydown', (ev) => {
    if (ev.key === 'Escape' && !$('#pair-overlay').classList.contains('hidden')) hidePair();
  });

  const pair = async (cred) => {
    try {
      const r = await fetch('/api/v1/pair', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ pin: cred, secret: cred, device_name: navigator.userAgent.slice(0, 32) }),
      });
      const data = await r.json();
      if (!data.ok) { showPair(data.error || 'Pairing failed'); return; }
      token = data.token;
      localStorage.setItem('tv_companion_token', token);
      hidePair();
      connectWs();
      loadVitals();
    } catch (e) { showPair('Connection error'); }
  };

  const sendWsOrHttp = (msg) => {
    if (ws && ws.readyState === 1) { ws.send(JSON.stringify(msg)); return; }
    if (msg.type === 'key') api('/api/v1/remote/key', { method: 'POST', json: { key: msg.key } }).catch((err) => notifyError('Key error', err));
    if (msg.type === 'text') api('/api/v1/remote/text', { method: 'POST', json: { text: msg.text } }).catch((err) => notifyError('Text error', err));
  };

  const connectWs = () => {
    if (!token) return;
    if (wsRetryTimer) { clearTimeout(wsRetryTimer); wsRetryTimer = null; }
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    ws = new WebSocket(`${proto}://${location.host}/ws?token=${encodeURIComponent(token)}`);
    ws.onopen = () => { wsRetryMs = 2500; $('#ws-dot').classList.add('ok'); $('#conn-label').textContent = 'Connected (Direct)'; };
    ws.onmessage = (ev) => {
      try {
        const msg = JSON.parse(ev.data);
        if (msg.type === 'vitals') renderVitals(msg.data);
      } catch (err) { console.warn('Companion WS message parse failed:', err); }
    };
    ws.onclose = () => {
      $('#ws-dot').classList.remove('ok');
      if (!token) { $('#conn-label').textContent = 'Signed out'; return; }
      $('#conn-label').textContent = 'Reconnecting…';
      wsRetryTimer = setTimeout(connectWs, wsRetryMs);
      wsRetryMs = Math.min(wsRetryMs * 2, 20000);
    };
  };

  const renderVitals = (v) => {
    if (!v) return;
    $('#tv-name').textContent = v.device_name || v.model || 'Smart TV';
    $('#v-cpu').textContent = `${v.cpu_percent || 0}%`;
    $('#v-ram').textContent = `${v.ram_used_pct || 0}%`;
    $('#v-disk').textContent = `${v.storage_free_gb || 0} GB`;
    const np = v.now_playing;
    if (np && np.active && np.title) {
      $('#now-playing').classList.remove('hidden');
      $('#np-state').textContent = (np.state || 'active').toUpperCase();
      $('#np-title').textContent = np.title;
      $('#np-artist').textContent = np.artist || np.package || '';
    } else {
      $('#now-playing').classList.add('hidden');
    }
  };

  const loadVitals = () => api('/api/v1/vitals').then(renderVitals).catch((err) => notifyError('Vitals error', err));
  const loadProcs = () => api('/api/v1/processes').then((d) => {
    const items = (d.processes || []).map((p) =>
      mk('div', { className: 'item' },
        mk('div', { className: 'item-meta' },
          mk('div', { className: 'item-title' }, String(p.label ?? '')),
          mk('div', { className: 'item-sub' }, `${p.package ?? ''} · ${p.rss_mb ?? ''} MB`),
        ),
        mk('button', {
          className: 'chip-btn',
          'aria-label': `Stop ${p.label ?? ''}`,
          onclick: async () => { await api('/api/v1/processes/stop', { method: 'POST', json: { package: p.package } }).catch((err) => notifyError('Stop error', err)); loadProcs(); },
        }, 'Stop'),
      ));
    renderList('#proc-list', items, 'No processes');
  }).catch((err) => notifyError('Processes error', err));

  const loadApps = () => api('/api/v1/apps').then((d) => {
    const items = (d.apps || []).map((a) =>
      mk('div', { className: 'item' },
        mk('div', { className: 'item-meta' },
          mk('div', { className: 'item-title' }, String(a.label ?? '')),
          mk('div', { className: 'item-sub' }, `${a.package ?? ''} · ${a.version || ''}`),
        ),
        mk('button', {
          className: 'chip-btn',
          'aria-label': `Open ${a.label ?? ''}`,
          onclick: () => api('/api/v1/apps/launch', { method: 'POST', json: { package: a.package } }).catch((err) => notifyError('Launch error', err)),
        }, 'Open'),
      ));
    renderList('#app-list', items, 'No apps');
  }).catch((err) => notifyError('Apps error', err));

  const loadFiles = () => api(`/api/v1/files?path=${encodeURIComponent(curDir)}`).then((d) => {
    curDir = d.path || '';
    $('#files-path').textContent = `/sdcard/${curDir}`;
    const items = (d.files || []).map((f) => {
      const actions = f.dir
        ? [mk('button', { className: 'chip-btn', 'aria-label': `Open folder ${f.name ?? ''}`, onclick: () => { curDir = f.path; loadFiles(); } }, 'Open')]
        : [
            f.is_apk ? mk('button', {
              className: 'chip-btn',
              'aria-label': `Install ${f.name ?? ''}`,
              onclick: async () => {
                $('#install-status').textContent = 'Installing…';
                try {
                  const r = await api('/api/v1/install/from_path', { method: 'POST', json: { path: f.path } });
                  $('#install-status').textContent = r.ok ? `Installed (${r.via})` : (r.error || 'Failed');
                } catch (err) {
                  $('#install-status').textContent = err?.message || 'Install failed';
                  notifyError('Install error', err);
                }
              },
            }, 'Install') : null,
            mk('a', { className: 'chip-btn', 'aria-label': `Download ${f.name ?? ''}`, href: `/api/v1/files/download?path=${encodeURIComponent(f.path)}&token=${encodeURIComponent(token)}` }, '↓'),
          ];
      return mk('div', { className: 'item' },
        mk('div', { className: 'item-meta' },
          mk('div', { className: 'item-title' }, `${f.dir ? '📁 ' : ''}${f.name ?? ''}`),
          mk('div', { className: 'item-sub' }, f.dir ? 'Folder' : `${(f.size / 1048576).toFixed(1)} MB`),
        ),
        mk('div', { className: 'row gap-sm' }, ...actions),
      );
    });
    renderList('#file-list', items, 'Empty folder');
  }).catch((err) => notifyError('Files error', err));

  const loadDebloat = () => api('/api/v1/debloat').then((d) => {
    const items = (d.items || []).map((i) =>
      mk('div', { className: 'item' },
        mk('div', { className: 'item-meta' },
          mk('div', { className: 'item-title' }, String(i.label ?? '')),
          mk('div', { className: 'item-sub' }, `${i.vendor ?? ''} · ${i.reason ?? ''}`),
        ),
        mk('button', {
          className: 'chip-btn',
          'aria-label': `${i.disabled ? 'Undo' : 'Disable'} ${i.label ?? ''}`,
          onclick: async () => {
            const ep = i.disabled ? '/api/v1/debloat/undo' : '/api/v1/debloat/apply';
            await api(ep, { method: 'POST', json: { packages: [i.package] } }).catch((err) => notifyError('Debloat error', err));
            loadDebloat();
          },
        }, i.disabled ? 'Undo' : 'Disable'),
      ));
    renderList('#debloat-list', items, 'No bloatware detected');
  }).catch((err) => notifyError('Debloat error', err));

  const loadTweaks = () => api('/api/v1/tweaks').then((d) => {
    dnsOn = d.private_dns_mode === 'hostname';
    $('#dns-toggle').textContent = dnsOn ? `ON (${d.private_dns_host})` : 'OFF';
  }).catch((err) => notifyError('Tweaks error', err));

  const loadTclTv = () => api('/api/v1/tv/tcl/state').then((d) => {
    const card = $('#tcl-tv-card'); if (!card) return;
    if (!d.supported) { card.classList.add('hidden'); return; }
    card.classList.remove('hidden');
    $('#tcl-audio-only-btn').textContent = d.audio_only ? 'ON (Screen Off)' : 'OFF';
    const sel = $('#tcl-audio-output-sel');
    if (sel && Array.isArray(d.audio_output_catalog)) {
      sel.replaceChildren(...d.audio_output_catalog.map((o) =>
        mk('option', { value: o.id, selected: o.id === d.audio_output }, String(o.label ?? ''))));
    }
  }).catch((err) => notifyError('TV state error', err));

  const loadTclAudit = () => api('/api/v1/tv/tcl/audit').then((d) => {
    const items = (d.items || []).map((i) =>
      mk('div', { className: 'item' },
        mk('div', { className: 'item-meta' },
          mk('div', { className: 'item-title' }, String(i.title ?? '')),
          mk('div', { className: 'item-sub' }, `${i.current ?? ''} → ${i.recommended ?? ''}`),
        ),
        i.is_optimal
          ? mk('span', {}, 'OK')
          : (i.can_auto_apply
            ? mk('button', {
              className: 'chip-btn',
              'aria-label': `Fix ${i.title ?? ''}`,
              onclick: async () => { await api('/api/v1/tv/tcl/optimize', { method: 'POST', json: { id: i.id } }).catch((err) => notifyError('Optimize error', err)); loadTclAudit(); },
            }, 'Fix')
            : mk('span', {}, 'Manual')),
      ));
    const list = $('#tcl-audit-list');
    if (list) list.replaceChildren(...items);
  }).catch((err) => notifyError('Audit error', err));

  const loadAccess = () => api('/api/v1/access').then((d) => {
    const items = (d.devices || []).map((dev) =>
      mk('div', { className: 'item' },
        mk('div', { className: 'item-meta' },
          mk('div', { className: 'item-title' }, String(dev.name ?? '')),
          mk('div', { className: 'item-sub' }, String(dev.ip ?? '')),
        ),
        mk('button', {
          className: 'chip-btn',
          'aria-label': `Revoke ${dev.name ?? ''}`,
          onclick: async () => { await api('/api/v1/access/revoke', { method: 'POST', json: { id: dev.id } }).catch((err) => notifyError('Revoke error', err)); loadAccess(); },
        }, 'Revoke'),
      ));
    renderList('#access-list', items, 'No paired devices');
  }).catch((err) => notifyError('Access error', err));

  // Wire UI
  $('#pair-btn').onclick = () => pair($('#pin-input').value.trim());
  $('#power-btn').onclick = () => sendWsOrHttp({ type: 'key', key: 'POWER' });
  $$('[data-key]').forEach((b) => b.onclick = () => sendWsOrHttp({ type: 'key', key: b.dataset.key }));
  $('#send-text-btn').onclick = () => { const v = $('#text-input').value; if (v) { sendWsOrHttp({ type: 'text', text: v }); $('#text-input').value = ''; } };
  $('#mode-dpad').onclick = () => { $('#dpad-view').classList.remove('hidden'); $('#touchpad-view').classList.add('hidden'); $('#mode-dpad').classList.add('active'); $('#mode-pad').classList.remove('active'); };
  $('#mode-pad').onclick = () => { $('#dpad-view').classList.add('hidden'); $('#touchpad-view').classList.remove('hidden'); $('#mode-pad').classList.add('active'); $('#mode-dpad').classList.remove('active'); };
  let px = 0, py = 0, moved = false;
  const pad = $('#touchpad-view');
  pad.ontouchstart = (e) => { px = e.touches[0].clientX; py = e.touches[0].clientY; moved = false; };
  pad.ontouchmove = (e) => { moved = true; e.preventDefault(); };
  pad.ontouchend = (e) => {
    const dx = Math.round(e.changedTouches[0].clientX - px);
    const dy = Math.round(e.changedTouches[0].clientY - py);
    if (!moved || (Math.abs(dx) < 12 && Math.abs(dy) < 12)) sendWsOrHttp({ type: 'key', key: 'DPAD_CENTER' });
    else if (Math.abs(dx) > Math.abs(dy)) sendWsOrHttp({ type: 'key', key: dx > 0 ? 'DPAD_RIGHT' : 'DPAD_LEFT' });
    else sendWsOrHttp({ type: 'key', key: dy > 0 ? 'DPAD_DOWN' : 'DPAD_UP' });
  };
  $('#refresh-procs').onclick = loadProcs;
  $('#refresh-apps').onclick = loadApps;
  $('#refresh-debloat').onclick = loadDebloat;
  $('#refresh-access').onclick = loadAccess;
  $('#files-up').onclick = () => { curDir = curDir.includes('/') ? curDir.slice(0, curDir.lastIndexOf('/')) : ''; loadFiles(); };
  $('#apk-file').onchange = async (e) => {
    const f = e.target.files[0]; if (!f) return;
    $('#install-status').textContent = `Uploading ${f.name}…`;
    try {
      const r = await fetch('/api/v1/install', { method: 'POST', headers: { 'Authorization': `Bearer ${token}`, 'X-Filename': encodeURIComponent(f.name) }, body: f });
      const d = await r.json();
      $('#install-status').textContent = d.ok ? `Installed via ${d.via}` : (d.error || 'Failed');
    } catch { $('#install-status').textContent = 'Upload failed'; }
  };
  $('#dns-toggle').onclick = async () => {
    await api('/api/v1/tweaks', { method: 'POST', json: { key: 'private_dns', value: dnsOn ? 'off' : 'dns.adguard-dns.com' } }).catch((err) => notifyError('DNS error', err));
    loadTweaks();
  };
  const tclAoBtn = $('#tcl-audio-only-btn'); if (tclAoBtn) tclAoBtn.onclick = async () => { await api('/api/v1/tv/tcl/audio_only', { method: 'POST', json: {} }).catch((err) => notifyError('Audio-only error', err)); loadTclTv(); };
  const tclOutSel = $('#tcl-audio-output-sel'); if (tclOutSel) tclOutSel.onchange = async () => { await api('/api/v1/tv/tcl/audio_output', { method: 'POST', json: { output: tclOutSel.value } }).catch((err) => notifyError('Audio output error', err)); loadTclTv(); };
  const tclSetBtn = $('#tcl-settings-btn'); if (tclSetBtn) tclSetBtn.onclick = () => api('/api/v1/tv/tcl/settings', { method: 'POST', json: { section: 'main' } }).catch((err) => notifyError('Settings error', err));
  const tclAuditBtn = $('#tcl-audit-btn'); if (tclAuditBtn) tclAuditBtn.onclick = loadTclAudit;
  const tclOptAllBtn = $('#tcl-optimize-all-btn'); if (tclOptAllBtn) tclOptAllBtn.onclick = async () => { await api('/api/v1/tv/tcl/optimize', { method: 'POST', json: { id: 'all' } }).catch((err) => notifyError('Optimize error', err)); loadTclAudit(); };
  $$('[data-anim]').forEach((b) => b.onclick = async () => { await api('/api/v1/tweaks', { method: 'POST', json: { key: 'animation_scale', value: b.dataset.anim } }).catch((err) => notifyError('Animation error', err)); loadTweaks(); });
  $('#clear-cache-btn').onclick = () => api('/api/v1/tweaks', { method: 'POST', json: { key: 'clear_caches', value: '' } }).catch((err) => notifyError('Cache clear error', err));
  $('#shell-run').onclick = async () => {
    const cmd = $('#shell-input').value.trim(); if (!cmd) return;
    $('#shell-out').textContent = 'Running…';
    try {
      const r = await api('/api/v1/shell', { method: 'POST', json: { command: cmd } });
      $('#shell-out').textContent = r.ok ? (r.output || '(no output)') : (r.error || 'Error');
    } catch (err) {
      $('#shell-out').textContent = err?.message || 'Error';
      notifyError('Shell error', err);
    }
  };
  $$('.nav').forEach((n) => n.onclick = () => {
    $$('.nav').forEach((x) => x.classList.remove('active')); n.classList.add('active');
    $$('.tab').forEach((t) => t.classList.remove('active')); $(`#tab-${n.dataset.tab}`).classList.add('active');
    if (n.dataset.tab === 'apps') { loadProcs(); loadApps(); }
    if (n.dataset.tab === 'files') loadFiles();
    if (n.dataset.tab === 'tweaks') { loadTweaks(); loadTclTv(); loadDebloat(); }
    if (n.dataset.tab === 'monitor') { loadVitals(); loadAccess(); }
  });

  // Auto-pair from QR URL hash (#pair=secret)
  const hashMatch = location.hash.match(/pair=([a-f0-9]+)/i);
  if (hashMatch) { history.replaceState(null, '', '/'); pair(hashMatch[1]); }
  else if (token) { connectWs(); loadVitals(); }
  else showPair();
})();
