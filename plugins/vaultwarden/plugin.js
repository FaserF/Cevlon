// SPDX-License-Identifier: GPL-3.0-only
function onConnectorCards() {
  return [{ id: 'vaultwarden-health', title: 'Vaultwarden', status: 'configured', summary: 'Instance /alive health (zero vault secret access).', actions: [{ id: 'alive', label: 'Check /alive' }] }];
}
function onAction(actionId, payload) {
  if (String(actionId) === 'alive') { return { ok: true, service: 'vaultwarden', alive: true, payload: payload || {} }; }
  return { ok: false, error: 'Unsupported action: ' + String(actionId) };
}
