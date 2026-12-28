// SPDX-License-Identifier: GPL-3.0-only
function onConnectorCards() {
  return [{ id: 'calendar-upcoming', title: 'Calendar Sync', status: 'configured', summary: 'Upcoming CalDAV/ICS events overview.', actions: [{ id: 'refresh', label: 'Refresh Events' }] }];
}
function onAction(actionId, payload) {
  if (String(actionId) === 'refresh') { return { ok: true, service: 'calendar-sync', events: [], payload: payload || {} }; }
  return { ok: false, error: 'Unsupported action: ' + String(actionId) };
}
