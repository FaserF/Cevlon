// SPDX-License-Identifier: GPL-3.0-only
function onConnectorCards() {
  return [{ id: 'nextcloud-health', title: 'Nextcloud', status: 'configured', summary: 'OCS status and recent activity.', actions: [{ id: 'status', label: 'Check OCS Status' }] }];
}
function onAction(actionId, payload) {
  if (String(actionId) === 'status') { return { ok: true, service: 'nextcloud', status: 'ready', payload: payload || {} }; }
  return { ok: false, error: 'Unsupported action: ' + String(actionId) };
}
