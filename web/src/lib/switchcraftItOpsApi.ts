// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";

export interface EntraUserItem {
  id: string;
  displayName?: string;
  userPrincipalName?: string;
  accountEnabled?: boolean;
}

export interface EntraGroupItem {
  id: string;
  displayName?: string;
  mailEnabled?: boolean;
  securityEnabled?: boolean;
}

export interface EntraLicenseItem {
  skuId: string;
  skuPartNumber?: string;
  consumedUnits?: number;
  prepaidUnits?: { enabled?: number };
}

export interface ExchangeMailboxItem {
  id: string;
  displayName?: string;
  mail?: string;
  userPrincipalName?: string;
  accountEnabled?: boolean;
  oof_enabled?: boolean;
}

export const fetchEntraUsers = (search = ""): Promise<{ ok: boolean; users?: EntraUserItem[] }> =>
  apiJson(`/api/v1/switchcraft/entra/users?search=${encodeURIComponent(search.trim())}`);

export const fetchEntraGroups = (): Promise<{ ok: boolean; groups?: EntraGroupItem[] }> =>
  apiJson("/api/v1/switchcraft/entra/groups");

export const fetchEntraLicenses = (): Promise<{ ok: boolean; licenses?: EntraLicenseItem[] }> =>
  apiJson("/api/v1/switchcraft/entra/licenses");

export const runEntraUserAction = (userId: string, action: string, extra: Record<string, unknown> = {}): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/entra/users/${encodeURIComponent(userId)}/actions`, {
    method: "POST",
    body: JSON.stringify({ action, ...extra }),
  });

export const fetchDirectoryUsers = (search = ""): Promise<{ ok: boolean; mode?: string; users?: Array<{ dn?: string; attrs?: Record<string, unknown> }> }> =>
  apiJson(`/api/v1/switchcraft/directory/users?search=${encodeURIComponent(search.trim())}`);

export const testDirectoryConnection = (): Promise<{ ok: boolean; mode?: string; url?: string; agent_id?: string }> =>
  apiJson("/api/v1/switchcraft/directory/test", { method: "POST", body: JSON.stringify({}) });

export const fetchExchangeMailboxes = (): Promise<{ ok: boolean; mailboxes?: ExchangeMailboxItem[] }> =>
  apiJson("/api/v1/switchcraft/exchange/mailboxes");

export const updateExchangeOoof = (mailboxId: string, payload: { status: string; internal_message?: string; external_message?: string }): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/exchange/mailboxes/${encodeURIComponent(mailboxId)}/ooof`, {
    method: "POST",
    body: JSON.stringify(payload),
  });

export const sendExchangeMail = (payload: { from: string; to: string; subject: string; body: string }): Promise<{ ok: boolean }> =>
  apiJson("/api/v1/switchcraft/exchange/send", { method: "POST", body: JSON.stringify(payload) });

export const fetchSwitchCraftTickets = (provider = ""): Promise<{ ok: boolean; provider?: string; tickets?: Array<Record<string, unknown>> }> =>
  apiJson(`/api/v1/switchcraft/tickets?provider=${encodeURIComponent(provider)}`);

export const createSwitchCraftTicket = (payload: { provider: string; title: string; description: string; project_key?: string }): Promise<{ ok: boolean; ticket_id?: string }> =>
  apiJson("/api/v1/switchcraft/tickets", { method: "POST", body: JSON.stringify(payload) });

export const commentSwitchCraftTicket = (ticketId: string, provider: string, comment: string): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/tickets/${encodeURIComponent(ticketId)}/comment`, {
    method: "POST",
    body: JSON.stringify({ provider, comment }),
  });

export const updateSwitchCraftTicketStatus = (ticketId: string, provider: string, status: string): Promise<{ ok: boolean }> =>
  apiJson(`/api/v1/switchcraft/tickets/${encodeURIComponent(ticketId)}/status`, {
    method: "PATCH",
    body: JSON.stringify({ provider, status }),
  });
