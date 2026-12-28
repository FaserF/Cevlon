// SPDX-License-Identifier: GPL-3.0-only
function onConnectorCards() {
  return [{ id: 'wiki-js-overview', title: 'Wiki.js', status: 'configured', summary: 'GraphQL knowledge-base search and recent pages.', actions: [{ id: 'search', label: 'Test Search' }] }];
}
function onSearch(query) {
  return [{ id: 'wiki-placeholder', title: 'Wiki.js query: ' + String(query || ''), source: 'wiki-js', type: 'page' }];
}
function onAction(actionId, payload) {
  if (String(actionId) === 'search') { return { ok: true, service: 'wiki-js', results: onSearch((payload || {}).query || '') }; }
  return { ok: false, error: 'Unsupported action: ' + String(actionId) };
}
