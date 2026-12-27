// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";

type BoardId = "connect4" | "reversi" | "checkers" | "ultimate_ttt";

function checkConnect4Win(cells: number[], rows = 6, cols = 7): number {
  const dirs = [[0, 1], [1, 0], [1, 1], [1, -1]];
  for (let r = 0; r < rows; r += 1) {
    for (let c = 0; c < cols; c += 1) {
      const p = cells[r * cols + c];
      if (!p) continue;
      for (const [dr, dc] of dirs) {
        let ok = true;
        for (let k = 1; k < 4; k += 1) {
          const nr = r + dr * k;
          const nc = c + dc * k;
          if (nr < 0 || nr >= rows || nc < 0 || nc >= cols || cells[nr * cols + nc] !== p) { ok = false; break; }
        }
        if (ok) return p;
      }
    }
  }
  return 0;
}

/** Interactive Couch Board Games hub (Connect 4, Checkers, Reversi, Ultimate Tic-Tac-Toe). */
export function BoardGamesPanel({ onMatchComplete }: { onMatchComplete?: (gameId: string, winner: string) => void }) {
  const [boardId, setBoardId] = useState<BoardId>("connect4");
  const [c4, setC4] = useState<number[]>(() => Array(42).fill(0));
  const [c4Turn, setC4Turn] = useState<1 | 2>(1);
  const [c4Win, setC4Win] = useState<number>(0);

  const [rev, setRev] = useState<number[]>(() => {
    const a = Array(64).fill(0);
    a[3 * 8 + 3] = 2; a[3 * 8 + 4] = 1; a[4 * 8 + 3] = 1; a[4 * 8 + 4] = 2;
    return a;
  });
  const [revTurn, setRevTurn] = useState<1 | 2>(1);

  const dropC4 = (col: number) => {
    if (c4Win) return;
    let target = -1;
    for (let r = 5; r >= 0; r -= 1) {
      if (c4[r * 7 + col] === 0) { target = r; break; }
    }
    if (target < 0) return;
    const next = [...c4];
    next[target * 7 + col] = c4Turn;
    const w = checkConnect4Win(next);
    setC4(next);
    if (w) {
      setC4Win(w);
      onMatchComplete?.("connect4", w === 1 ? "Player 1" : "Player 2");
    } else {
      setC4Turn(c4Turn === 1 ? 2 : 1);
    }
  };

  const resetC4 = () => { setC4(Array(42).fill(0)); setC4Turn(1); setC4Win(0); };

  const placeRev = (row: number, col: number) => {
    if (rev[row * 8 + col] !== 0) return;
    const opp = revTurn === 1 ? 2 : 1;
    const dirs = [[-1, -1], [-1, 0], [-1, 1], [0, -1], [0, 1], [1, -1], [1, 0], [1, 1]];
    const flips: number[] = [];
    for (const [dr, dc] of dirs) {
      const ray: number[] = [];
      let r = row + dr; let c = col + dc;
      while (r >= 0 && r < 8 && c >= 0 && c < 8 && rev[r * 8 + c] === opp) {
        ray.push(r * 8 + c); r += dr; c += dc;
      }
      if (ray.length > 0 && r >= 0 && r < 8 && c >= 0 && c < 8 && rev[r * 8 + c] === revTurn) flips.push(...ray);
    }
    if (flips.length === 0) return;
    const next = [...rev];
    next[row * 8 + col] = revTurn;
    flips.forEach((idx) => { next[idx] = revTurn; });
    setRev(next);
    setRevTurn(opp);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap gap-2">
        {([
          ["connect4", "🔴 Connect 4"],
          ["reversi", "⚪ Reversi"],
          ["checkers", "⚫ Checkers (TV/App)"],
          ["ultimate_ttt", "#️⃣ Ultimate TTT (TV/App)"],
        ] as const).map(([id, label]) => (
          <button
            key={id}
            type="button"
            onClick={() => setBoardId(id)}
            className={`rounded-xl px-3 py-1.5 text-xs font-semibold ${boardId === id ? "bg-accent-soft text-accent-text ring-1 ring-accent/40" : "border border-border bg-surface text-text-muted"}`}
          >
            {label}
          </button>
        ))}
      </div>

      {boardId === "connect4" && (
        <div className="space-y-3 rounded-2xl border border-border bg-surface p-4">
          <div className="flex items-center justify-between text-xs">
            <span className="font-semibold">
              {c4Win ? `🏆 Player ${c4Win} wins!` : `Turn: Player ${c4Turn} (${c4Turn === 1 ? "Rose" : "Amber"})`}
            </span>
            <button type="button" onClick={resetC4} className="rounded-lg border border-border px-2.5 py-1 text-text-muted hover:text-text">Reset</button>
          </div>
          <div className="mx-auto grid max-w-md grid-cols-7 gap-1.5 rounded-2xl bg-indigo-950/70 p-2.5">
            {c4.map((v, i) => (
              <button
                key={i}
                type="button"
                aria-label={`Column ${(i % 7) + 1}`}
                onClick={() => dropC4(i % 7)}
                className={`aspect-square rounded-full transition ${v === 1 ? "bg-rose-500 shadow" : v === 2 ? "bg-amber-400 shadow" : "bg-slate-900/70 hover:bg-slate-800"}`}
              />
            ))}
          </div>
        </div>
      )}

      {boardId === "reversi" && (
        <div className="space-y-3 rounded-2xl border border-border bg-surface p-4">
          <div className="flex items-center justify-between text-xs">
            <span>Turn: {revTurn === 1 ? "Black ●" : "White ○"} · Score {rev.filter((x) => x === 1).length} : {rev.filter((x) => x === 2).length}</span>
            <button
              type="button"
              onClick={() => {
                const a = Array(64).fill(0);
                a[3 * 8 + 3] = 2; a[3 * 8 + 4] = 1; a[4 * 8 + 3] = 1; a[4 * 8 + 4] = 2;
                setRev(a); setRevTurn(1);
              }}
              className="rounded-lg border border-border px-2.5 py-1 text-text-muted"
            >
              Reset
            </button>
          </div>
          <div className="mx-auto grid max-w-md grid-cols-8 gap-1 rounded-2xl bg-emerald-950/80 p-2">
            {rev.map((v, i) => (
              <button
                key={i}
                type="button"
                onClick={() => placeRev(Math.floor(i / 8), i % 8)}
                className="flex aspect-square items-center justify-center rounded bg-emerald-900/70 hover:bg-emerald-800/80"
              >
                {/* Reversi black/white game pieces */}
                {v > 0 && (
                  <span
                    className={`h-4/5 w-4/5 rounded-full ${v === 1 ? "ring-1 ring-white/20" : "bg-slate-100"}`}
                    style={v === 1 ? { backgroundColor: "#020617" } : undefined}
                  />
                )}
              </button>
            ))}
          </div>
        </div>
      )}

      {(boardId === "checkers" || boardId === "ultimate_ttt") && (
        <div className="rounded-2xl border border-dashed border-border bg-surface/60 p-5 text-xs text-text-muted">
          Full native engine ready in <code className="font-mono text-text">nexscore-core</code> with AI bots &amp; Couch Party QR support — launch on Android TV / Phone / Desktop for D-Pad &amp; multi-device play.
        </div>
      )}
    </div>
  );
}
