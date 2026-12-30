// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { Send, Sparkles, X } from "lucide-react";
import { useI18n } from "../../i18n";
import { sendAiChat, type AiChatMessage, type SwitchCraftAnalyzeResult } from "../../lib/switchcraftApi";
import { useDialogA11y } from "../../lib/useDialogA11y";

export interface AiHelperDrawerProps {
  open: boolean;
  onClose: () => void;
  analysis?: SwitchCraftAnalyzeResult | null;
}

export function AiHelperDrawer({ open, onClose, analysis }: AiHelperDrawerProps) {
  const { t } = useI18n();
  const [messages, setMessages] = useState<AiChatMessage[]>([]);
  const [input, setInput] = useState("");
  const [busy, setBusy] = useState(false);
  const dialogRef = useDialogA11y({ open, onClose });

  if (!open) return null;

  const handleSend = async (promptOverride?: string) => {
    const content = (promptOverride ?? input).trim();
    if (!content || busy) return;
    const nextMessages: AiChatMessage[] = [...messages, { role: "user", content }];
    setMessages(nextMessages);
    if (!promptOverride) setInput("");
    setBusy(true);
    try {
      const ctx = analysis ? ({ ...analysis } as unknown as Record<string, unknown>) : undefined;
      const res = await sendAiChat(nextMessages, ctx);
      setMessages([...nextMessages, { role: "assistant", content: res.reply || t("common.error"), source: res.source }]);
    } catch {
      setMessages([...nextMessages, { role: "assistant", content: t("common.error"), source: "error" }]);
    } finally {
      setBusy(false);
    }
  };

  return createPortal(
    <div ref={dialogRef} tabIndex={-1} className="fixed inset-0 z-50 flex justify-end bg-black/40" role="dialog" aria-modal="true" aria-label={t("switchcraft.ai_helper_title")}>
      <div className="flex h-full w-full max-w-md flex-col border-l border-border bg-surface shadow-2xl">
        <div className="flex items-center justify-between border-b border-border px-4 py-3">
          <div className="flex items-center gap-2 text-sm font-semibold text-text">
            <Sparkles className="h-4 w-4 text-accent-text" aria-hidden="true" />
            {t("switchcraft.ai_helper_title")}
          </div>
          <button type="button" onClick={onClose} aria-label={t("common.close")} className="rounded-lg p-1 text-text-muted hover:text-text">
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
        <div className="flex-1 space-y-3 overflow-y-auto p-4">
          {messages.length === 0 && (
            <div className="space-y-2 text-xs text-text-muted">
              <p>{t("switchcraft.ai_helper_hint")}</p>
              <div className="flex flex-wrap gap-1.5">
                {["Exit code 1603", "Detection rule", "PSADT v4 script"].map((q) => (
                  <button
                    key={q}
                    type="button"
                    onClick={() => void handleSend(q)}
                    className="rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-[11px] text-text hover:border-accent/40"
                  >
                    {q}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((m, idx) => (
            <div
              key={`${idx}-${m.role}`}
              className={`rounded-xl px-3 py-2 text-xs whitespace-pre-wrap ${
                m.role === "user" ? "ml-8 bg-accent-soft text-accent-text" : "mr-6 border border-border bg-bg/70 text-text"
              }`}
            >
              {m.content}
              {m.source && m.role === "assistant" && (
                <div className="mt-1 text-[10px] uppercase text-text-muted">{m.source}</div>
              )}
            </div>
          ))}
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void handleSend();
          }}
          className="flex gap-2 border-t border-border p-3"
        >
          <input
            type="text"
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder={t("switchcraft.ai_helper_placeholder")}
            className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text"
          />
          <button
            type="submit"
            disabled={busy || !input.trim()}
            aria-label="Send message"
            className="inline-flex items-center gap-1 rounded-xl bg-accent px-3 py-2 text-xs font-semibold text-on-accent disabled:opacity-50"
          >
            <Send className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </form>
      </div>
    </div>,
    document.body,
  );
}
