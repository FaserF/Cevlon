// SPDX-License-Identifier: GPL-3.0-only
export type SpectralVerdict =
  | "checking"
  | "lossless_verified"
  | "high_res_verified"
  | "bit_depth_16_only"
  | "upsampled"
  | "lossy_source"
  | "not_confirmed"
  | "unknown";

export interface SignalPathReport {
  codec: string;
  sampleRateHz: number;
  bitDepth: number;
  bitrateKbps: number;
  spectralCutoffHz: number;
  verdict: SpectralVerdict;
  label: string;
}

export function analyzeSpectralShelf(
  fftMagnitudesDb: Float32Array | number[],
  sampleRateHz: number,
  noiseFloorDb = -82,
  bitDepth = 16,
  lowByteActive = true,
): { cutoffHz: number; verdict: SpectralVerdict } {
  const bins = fftMagnitudesDb.length;
  if (bins === 0 || sampleRateHz <= 0) {
    return { cutoffHz: 0, verdict: "unknown" };
  }
  const nyquist = sampleRateHz / 2;
  const binHz = nyquist / bins;

  const midLo = Math.max(0, Math.floor(500 / binHz));
  const midHi = Math.min(bins - 1, Math.floor(10000 / binHz));
  let midPowerSum = 0;
  for (let i = midLo; i <= midHi; i += 1) {
    const db = fftMagnitudesDb[i] ?? -120;
    midPowerSum += 10 ** (db / 10);
  }
  const midAvg = 10 * Math.log10(Math.max(1e-18, midPowerSum / Math.max(1, midHi - midLo + 1)));
  if (midAvg < -65) {
    return { cutoffHz: 0, verdict: "checking" };
  }

  const threshold = Math.max(noiseFloorDb, midAvg - 28);
  let highestActiveBin = 0;
  for (let i = bins - 1; i >= 0; i -= 1) {
    if ((fftMagnitudesDb[i] ?? -120) > threshold) {
      highestActiveBin = i;
      break;
    }
  }
  const cutoffHz = Math.round(highestActiveBin * binHz);
  if (sampleRateHz > 48_000 && cutoffHz > 24_000) {
    return {
      cutoffHz,
      verdict: bitDepth >= 24 && !lowByteActive ? "bit_depth_16_only" : "high_res_verified",
    };
  }
  if (sampleRateHz > 48_000 && cutoffHz < 22_500) {
    return { cutoffHz, verdict: "upsampled" };
  }
  if (cutoffHz > 0 && cutoffHz < 19_600) {
    return { cutoffHz, verdict: "lossy_source" };
  }
  if (cutoffHz >= 19_600 && cutoffHz < 21_200) {
    return { cutoffHz, verdict: "not_confirmed" };
  }
  if (cutoffHz >= 21_500) {
    return {
      cutoffHz,
      verdict: bitDepth >= 24 && !lowByteActive ? "bit_depth_16_only" : "lossless_verified",
    };
  }
  return { cutoffHz, verdict: "unknown" };
}

export function buildSignalPathReport(input: {
  codec: string;
  sampleRateHz: number;
  bitDepth?: number;
  bitrateKbps?: number;
  fftMagnitudesDb?: Float32Array | number[];
  lowByteActive?: boolean;
}): SignalPathReport {
  const bitDepth = input.bitDepth ?? 16;
  const { cutoffHz, verdict } = input.fftMagnitudesDb
    ? analyzeSpectralShelf(input.fftMagnitudesDb, input.sampleRateHz, -82, bitDepth, input.lowByteActive ?? true)
    : { cutoffHz: 0, verdict: "unknown" as SpectralVerdict };

  const label =
    verdict === "high_res_verified"
      ? `Hi-Res Verified (${(cutoffHz / 1000).toFixed(1)} kHz)`
      : verdict === "lossless_verified"
        ? "Lossless Verified (21.5 kHz+)"
        : verdict === "bit_depth_16_only"
          ? "16-bit PCM in 24-bit Container"
          : verdict === "upsampled"
            ? `Upsampled Warning (${(cutoffHz / 1000).toFixed(1)} kHz cutoff)`
            : verdict === "lossy_source"
              ? `Lossy Source (${(cutoffHz / 1000).toFixed(1)} kHz shelf)`
              : verdict === "not_confirmed"
                ? `Not Confirmed (${(cutoffHz / 1000).toFixed(1)} kHz)`
                : verdict === "checking"
                  ? "Analyzing loud frames…"
                  : input.codec.trim()
                    ? input.sampleRateHz > 0
                      ? `${input.codec.toUpperCase()} · ${Math.round(input.sampleRateHz / 1000)} kHz`
                      : input.codec.toUpperCase()
                    : input.sampleRateHz > 0
                      ? `Audio · ${Math.round(input.sampleRateHz / 1000)} kHz`
                      : "Streaming Audio";

  return {
    codec: input.codec,
    sampleRateHz: input.sampleRateHz,
    bitDepth,
    bitrateKbps: input.bitrateKbps ?? 0,
    spectralCutoffHz: cutoffHz,
    verdict,
    label,
  };
}
