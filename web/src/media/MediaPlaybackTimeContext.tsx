// SPDX-License-Identifier: GPL-3.0-only
import React, { createContext, useContext, useMemo } from "react";

export interface LiveFftSnapshot {
  bins: Float32Array;
  sampleRateHz: number;
}

export interface MediaPlaybackTimeValue {
  positionSec: number;
  durationSec: number;
  liveFft: LiveFftSnapshot | null;
}

const DEFAULT_TIME: MediaPlaybackTimeValue = {
  positionSec: 0,
  durationSec: 0,
  liveFft: null,
};

const MediaPlaybackTimeContext = createContext<MediaPlaybackTimeValue>(DEFAULT_TIME);

export function MediaPlaybackTimeProvider({
  positionSec,
  durationSec,
  liveFft,
  children,
}: MediaPlaybackTimeValue & { children: React.ReactNode }) {
  const value = useMemo(
    () => ({ positionSec, durationSec, liveFft }),
    [positionSec, durationSec, liveFft],
  );
  return (
    <MediaPlaybackTimeContext.Provider value={value}>
      {children}
    </MediaPlaybackTimeContext.Provider>
  );
}

export function useMediaPlaybackTime(): MediaPlaybackTimeValue {
  return useContext(MediaPlaybackTimeContext);
}
