// SPDX-License-Identifier: GPL-3.0-only
import {
  EQ_FREQUENCIES_HZ,
  createSoftKneeLimiterNode,
  ensureAudioContextRunning,
  type AudioLabConfig,
} from "./audioLabEngine";
import type { DeckId } from "./deckStateMachine";
import { computeCrossfadeGains, PodcastSilenceDetector, type CrossfadeCurve } from "./audioCrossfade";

/**
 * WebAudio DSP graph supporting dual-deck crossfade, 10-band BiquadFilterNode EQ,
 * Mid-Side vocal suppression (Karaoke), soft-knee limiter, and live FFT spectral analysis.
 */
export class WebAudioDspGraph {
  private ctx: AudioContext | null = null;
  private deckGainA: GainNode | null = null;
  private deckGainB: GainNode | null = null;
  private deckBassA: BiquadFilterNode | null = null;
  private deckBassB: BiquadFilterNode | null = null;
  private eqNodes: BiquadFilterNode[] = [];
  private dryGain: GainNode | null = null;
  private karaokeGain: GainNode | null = null;
  private reverbSend: GainNode | null = null;
  private crossfeedGain: GainNode | null = null;
  private stereoWidthMid: GainNode | null = null;
  private stereoWidthSide: GainNode | null = null;
  private analyser: AnalyserNode | null = null;
  private masterGain: GainNode | null = null;
  private connectedElements = new WeakSet<HTMLAudioElement>();
  private fftBuffer: Float32Array<ArrayBuffer> | null = null;
  private timeDomainBuffer: Float32Array<ArrayBuffer> | null = null;
  private crossfadeCurve: CrossfadeCurve = "equal_power";
  private silenceDetector = new PodcastSilenceDetector(-42, 600);

  private ensureContext(): AudioContext | null {
    if (this.ctx) return this.ctx;
    if (typeof window === "undefined") return null;
    const AudioCtx =
      window.AudioContext ??
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return null;
    try {
      const ctx = new AudioCtx();
      this.ctx = ctx;

      const mixBus = ctx.createGain();
      mixBus.gain.value = 1;

      this.deckBassA = ctx.createBiquadFilter();
      this.deckBassA.type = "lowshelf";
      this.deckBassA.frequency.value = 180;
      this.deckBassA.gain.value = 0;
      this.deckGainA = ctx.createGain();
      this.deckGainA.gain.value = 1;
      this.deckGainA.connect(this.deckBassA);
      this.deckBassA.connect(mixBus);

      this.deckBassB = ctx.createBiquadFilter();
      this.deckBassB.type = "lowshelf";
      this.deckBassB.frequency.value = 180;
      this.deckBassB.gain.value = 0;
      this.deckGainB = ctx.createGain();
      this.deckGainB.gain.value = 0;
      this.deckGainB.connect(this.deckBassB);
      this.deckBassB.connect(mixBus);

      // 10-band Peaking EQ chain
      let head: AudioNode = mixBus;
      this.eqNodes = EQ_FREQUENCIES_HZ.map((freq) => {
        const filter = ctx.createBiquadFilter();
        filter.type = "peaking";
        filter.frequency.value = freq;
        filter.Q.value = 1.4;
        filter.gain.value = 0;
        head.connect(filter);
        head = filter;
        return filter;
      });

      // Dry path + 180 Hz bass-preserving Mid-Side Vocal Suppression (Karaoke)
      this.dryGain = ctx.createGain();
      this.dryGain.gain.value = 1;
      head.connect(this.dryGain);

      this.karaokeGain = ctx.createGain();
      this.karaokeGain.gain.value = 0;
      const bassKeep = ctx.createBiquadFilter();
      bassKeep.type = "lowpass";
      bassKeep.frequency.value = 180;
      const hiPass = ctx.createBiquadFilter();
      hiPass.type = "highpass";
      hiPass.frequency.value = 180;
      const splitter = ctx.createChannelSplitter(2);
      const invertR = ctx.createGain();
      invertR.gain.value = -1;
      const sideSum = ctx.createGain();
      sideSum.gain.value = 0.85;
      const merger = ctx.createChannelMerger(2);

      head.connect(bassKeep);
      bassKeep.connect(this.karaokeGain);
      head.connect(hiPass);
      hiPass.connect(splitter);
      splitter.connect(sideSum, 0);
      splitter.connect(invertR, 1);
      invertR.connect(sideSum);
      sideSum.connect(merger, 0, 0);
      sideSum.connect(merger, 0, 1);
      merger.connect(this.karaokeGain);

      const postMix = ctx.createGain();
      this.dryGain.connect(postMix);
      this.karaokeGain.connect(postMix);

      // Active Mid/Side stereo width stage feeding limiter
      const msSplit = ctx.createChannelSplitter(2);
      const msMerge = ctx.createChannelMerger(2);
      const mFromL = ctx.createGain();
      const mFromR = ctx.createGain();
      mFromL.gain.value = 0.5;
      mFromR.gain.value = 0.5;
      const sFromL = ctx.createGain();
      const sFromR = ctx.createGain();
      sFromL.gain.value = 0.5;
      sFromR.gain.value = -0.5;
      const mBus = ctx.createGain();
      const sBus = ctx.createGain();
      this.stereoWidthMid = ctx.createGain();
      this.stereoWidthMid.gain.value = 1;
      this.stereoWidthSide = ctx.createGain();
      this.stereoWidthSide.gain.value = 1;
      const sNeg = ctx.createGain();
      sNeg.gain.value = -1;

      postMix.connect(msSplit);
      msSplit.connect(mFromL, 0);
      msSplit.connect(mFromR, 1);
      mFromL.connect(mBus);
      mFromR.connect(mBus);
      mBus.connect(this.stereoWidthMid);

      msSplit.connect(sFromL, 0);
      msSplit.connect(sFromR, 1);
      sFromL.connect(sBus);
      sFromR.connect(sBus);
      sBus.connect(this.stereoWidthSide);
      this.stereoWidthSide.connect(sNeg);

      this.stereoWidthMid.connect(msMerge, 0, 0);
      this.stereoWidthMid.connect(msMerge, 0, 1);
      this.stereoWidthSide.connect(msMerge, 0, 0);
      sNeg.connect(msMerge, 0, 1);

      const limiter = createSoftKneeLimiterNode(ctx);
      msMerge.connect(limiter);

      // Procedural impulse ConvolverNode reverb bus (feeds limiter directly — no feedback loop)
      const convolver = ctx.createConvolver();
      convolver.buffer = this.createImpulseBuffer(ctx, 1.4, 2.2);
      this.reverbSend = ctx.createGain();
      this.reverbSend.gain.value = 0;
      msMerge.connect(this.reverbSend);
      this.reverbSend.connect(convolver);
      convolver.connect(limiter);

      // True L<->R headphone crossfeed (0.3 ms delay + 700 Hz lowpass, swapped channels)
      this.crossfeedGain = ctx.createGain();
      this.crossfeedGain.gain.value = 0;
      const xfSplit = ctx.createChannelSplitter(2);
      const xfMerge = ctx.createChannelMerger(2);
      const xfDelayL = ctx.createDelay(0.01);
      const xfDelayR = ctx.createDelay(0.01);
      xfDelayL.delayTime.value = 0.0003;
      xfDelayR.delayTime.value = 0.0003;
      const xfLpL = ctx.createBiquadFilter();
      const xfLpR = ctx.createBiquadFilter();
      xfLpL.type = "lowpass";
      xfLpR.type = "lowpass";
      xfLpL.frequency.value = 700;
      xfLpR.frequency.value = 700;
      msMerge.connect(this.crossfeedGain);
      this.crossfeedGain.connect(xfSplit);
      xfSplit.connect(xfDelayL, 0);
      xfDelayL.connect(xfLpL);
      xfLpL.connect(xfMerge, 0, 1); // L -> R
      xfSplit.connect(xfDelayR, 1);
      xfDelayR.connect(xfLpR);
      xfLpR.connect(xfMerge, 0, 0); // R -> L
      xfMerge.connect(limiter);

      this.analyser = ctx.createAnalyser();
      this.analyser.fftSize = 2048;
      this.analyser.smoothingTimeConstant = 0.7;
      limiter.connect(this.analyser);

      this.masterGain = ctx.createGain();
      this.masterGain.gain.value = 1;
      this.analyser.connect(this.masterGain);
      this.masterGain.connect(ctx.destination);

      this.fftBuffer = new Float32Array(new ArrayBuffer(this.analyser.frequencyBinCount * 4));
      this.timeDomainBuffer = new Float32Array(new ArrayBuffer(this.analyser.fftSize * 4));
      return ctx;
    } catch {
      return null;
    }
  }

  attachDecks(elA: HTMLAudioElement | null, elB: HTMLAudioElement | null): boolean {
    const ctx = this.ensureContext();
    if (!ctx) return false;
    try {
      if (elA && !this.connectedElements.has(elA) && this.deckGainA) {
        const srcA = ctx.createMediaElementSource(elA);
        srcA.connect(this.deckGainA);
        this.connectedElements.add(elA);
      }
      if (elB && !this.connectedElements.has(elB) && this.deckGainB) {
        const srcB = ctx.createMediaElementSource(elB);
        srcB.connect(this.deckGainB);
        this.connectedElements.add(elB);
      }
      return true;
    } catch {
      return false;
    }
  }

  async resume(): Promise<boolean> {
    return ensureAudioContextRunning(this.ctx);
  }

  applyConfig(cfg: AudioLabConfig): void {
    const ctx = this.ctx;
    if (!ctx) return;
    const now = ctx.currentTime;
    for (let i = 0; i < this.eqNodes.length; i += 1) {
      const node = this.eqNodes[i];
      const band = cfg.eqBands[i];
      if (!node || !band) continue;
      node.frequency.setTargetAtTime(band.frequencyHz, now, 0.02);
      node.Q.setTargetAtTime(band.q || 1.4, now, 0.02);
      node.gain.setTargetAtTime(band.gainDb, now, 0.02);
    }
    if (this.dryGain && this.karaokeGain) {
      this.dryGain.gain.setTargetAtTime(cfg.vocalSuppress ? 0 : 1, now, 0.04);
      this.karaokeGain.gain.setTargetAtTime(cfg.vocalSuppress ? 1 : 0, now, 0.04);
    }
    if (this.reverbSend) {
      const wet = Math.max(0, Math.min(0.85, cfg.reverbMix ?? 0));
      this.reverbSend.gain.setTargetAtTime(wet, now, 0.05);
    }
    this.crossfadeCurve = cfg.crossfadeCurve ?? "equal_power";
    if (!cfg.silenceTrimmerEnabled) this.silenceDetector.reset();
    if (this.crossfeedGain) {
      const rawXf = Number.isFinite(cfg.crossfeed) ? cfg.crossfeed : 0;
      const xf = Math.max(0, Math.min(1, rawXf)) * 0.25;
      this.crossfeedGain.gain.setTargetAtTime(xf, now, 0.05);
    }
    if (this.stereoWidthSide) {
      const width = Math.max(0, Math.min(2.5, cfg.stereoWidth ?? 1));
      this.stereoWidthSide.gain.setTargetAtTime(width, now, 0.05);
    }
    if (this.masterGain) {
      const targetLufs = cfg.loudnessTargetLufs ?? -14;
      const deltaDb = Math.max(-12, Math.min(6, targetLufs - -14));
      const gain = Math.pow(10, deltaDb / 20);
      this.masterGain.gain.setTargetAtTime(gain, now, 0.08);
    }
  }

  private createImpulseBuffer(ctx: AudioContext, durationSec: number, decay: number): AudioBuffer {
    const length = Math.max(1, Math.floor(ctx.sampleRate * durationSec));
    const buffer = ctx.createBuffer(2, length, ctx.sampleRate);
    for (let ch = 0; ch < 2; ch += 1) {
      const data = buffer.getChannelData(ch);
      for (let i = 0; i < length; i += 1) {
        const env = Math.pow(1 - i / length, decay);
        data[i] = (Math.random() * 2 - 1) * env * 0.5;
      }
    }
    return buffer;
  }

  setDeckGains(gainA: number, gainB: number, rampSec = 0): void {
    const ctx = this.ctx;
    if (!ctx || !this.deckGainA || !this.deckGainB) return;
    const now = ctx.currentTime;
    const a = Math.max(0, Math.min(1, gainA));
    const b = Math.max(0, Math.min(1, gainB));
    if (rampSec > 0.05) {
      this.deckGainA.gain.cancelScheduledValues(now);
      this.deckGainB.gain.cancelScheduledValues(now);
      this.deckGainA.gain.setValueAtTime(this.deckGainA.gain.value, now);
      this.deckGainB.gain.setValueAtTime(this.deckGainB.gain.value, now);
      this.deckGainA.gain.linearRampToValueAtTime(a, now + rampSec);
      this.deckGainB.gain.linearRampToValueAtTime(b, now + rampSec);
    } else {
      this.deckGainA.gain.setValueAtTime(a, now);
      this.deckGainB.gain.setValueAtTime(b, now);
    }
  }

  crossfadeTo(targetDeck: DeckId, durationSec: number): void {
    this.crossfadeBeatAware(targetDeck, durationSec, true);
  }

  /** Beat-aware bass-swap crossfade using the active curve + low-shelf bass swap. */
  crossfadeBeatAware(targetDeck: DeckId, durationSec: number, bassSwap = true, curve?: CrossfadeCurve): void {
    const ctx = this.ctx;
    if (!ctx || !this.deckGainA || !this.deckGainB) {
      if (targetDeck === "A") this.setDeckGains(1, 0, durationSec);
      else this.setDeckGains(0, 1, durationSec);
      return;
    }
    const now = ctx.currentTime;
    const dur = Math.max(0.05, durationSec);
    const outGain = targetDeck === "A" ? this.deckGainB : this.deckGainA;
    const inGain = targetDeck === "A" ? this.deckGainA : this.deckGainB;
    const outBass = targetDeck === "A" ? this.deckBassB : this.deckBassA;
    const inBass = targetDeck === "A" ? this.deckBassA : this.deckBassB;

    const steps = 16;
    const activeCurve = curve ?? this.crossfadeCurve;
    const outCurve = new Float32Array(steps);
    const inCurve = new Float32Array(steps);
    for (let i = 0; i < steps; i += 1) {
      const p = i / (steps - 1);
      const [outG, inG] = computeCrossfadeGains(activeCurve, p);
      outCurve[i] = outG;
      inCurve[i] = inG;
    }
    outGain.gain.cancelScheduledValues(now);
    inGain.gain.cancelScheduledValues(now);
    outGain.gain.setValueCurveAtTime(outCurve, now, dur);
    inGain.gain.setValueCurveAtTime(inCurve, now, dur);

    if (bassSwap && outBass && inBass) {
      const swapMid = now + dur * 0.45;
      const swapEnd = now + dur * 0.65;
      outBass.gain.cancelScheduledValues(now);
      inBass.gain.cancelScheduledValues(now);
      outBass.gain.setValueAtTime(0, now);
      inBass.gain.setValueAtTime(-14, now);
      outBass.gain.setValueAtTime(0, swapMid);
      inBass.gain.setValueAtTime(-14, swapMid);
      outBass.gain.linearRampToValueAtTime(-14, swapEnd);
      inBass.gain.linearRampToValueAtTime(0, swapEnd);
      outBass.gain.setValueAtTime(0, now + dur + 0.05);
    }
  }

  readRmsDbfs(): number | null {
    if (!this.analyser || !this.timeDomainBuffer) return null;
    this.analyser.getFloatTimeDomainData(this.timeDomainBuffer);
    let sumSq = 0;
    for (let i = 0; i < this.timeDomainBuffer.length; i += 1) {
      const s = this.timeDomainBuffer[i];
      sumSq += s * s;
    }
    const rms = Math.sqrt(sumSq / this.timeDomainBuffer.length);
    return 20 * Math.log10(Math.max(rms, 1e-6));
  }

  evaluateSilenceSkip(enabled: boolean, frameMs: number): boolean {
    if (!enabled) {
      this.silenceDetector.reset();
      return false;
    }
    const rms = this.readRmsDbfs();
    if (rms === null || !Number.isFinite(rms) || rms <= -119) {
      this.silenceDetector.reset();
      return false;
    }
    return this.silenceDetector.feedFrame(rms, frameMs);
  }

  readSpectrum(): { fftMagnitudesDb: Float32Array; sampleRateHz: number } | null {
    if (!this.analyser || !this.ctx || !this.fftBuffer) return null;
    this.analyser.getFloatFrequencyData(this.fftBuffer);
    return { fftMagnitudesDb: this.fftBuffer, sampleRateHz: this.ctx.sampleRate };
  }

  dispose(): void {
    if (this.ctx && this.ctx.state !== "closed") {
      void this.ctx.close().catch(() => undefined);
    }
    this.ctx = null;
    this.eqNodes = [];
    this.analyser = null;
  }
}
