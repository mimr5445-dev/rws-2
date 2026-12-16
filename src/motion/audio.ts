import type { MusicTrackId } from "./catalog";

/** نوع الارتطام: يحدد الصوت المسموع. كل سلاح له صوت مختلف، ولا يُستخدم صوت واحد للجميع. */
export type ImpactKind = "generic" | "ballistic" | "rocket" | "missile" | "shell";
/**
 * معاملات الاحتياطي الاصطناعي لكل ارتطام. الـ generic هو الصوت الأصلي دون تغيير.
 * subFrom/subTo: تردد الثقل بالهرتز. cutFrom/cutTo: حدّة الضوضاء. dur: الطول بالثانية.
 */
const BOOM_PROFILES: Record<ImpactKind, { subFrom: number; subTo: number; subGain: number; cutFrom: number; cutTo: number; noiseGain: number; dur: number }> = {
  generic: { subFrom: 64, subTo: 22, subGain: 0.95, cutFrom: 980, cutTo: 85, noiseGain: 0.82, dur: 1.45 },
  ballistic: { subFrom: 46, subTo: 16, subGain: 1.0, cutFrom: 620, cutTo: 55, noiseGain: 0.95, dur: 2.2 },
  missile: { subFrom: 92, subTo: 34, subGain: 0.8, cutFrom: 1900, cutTo: 160, noiseGain: 0.7, dur: 1.1 },
  rocket: { subFrom: 120, subTo: 58, subGain: 0.6, cutFrom: 2600, cutTo: 420, noiseGain: 0.75, dur: 0.7 },
  shell: { subFrom: 150, subTo: 70, subGain: 0.9, cutFrom: 3000, cutTo: 500, noiseGain: 0.6, dur: 0.5 },
};

/** نوع الإطلاق: يحدد صوت البداية لكل سلاح. */
export type LaunchKind = "missile" | "rocket" | "ballistic" | "shell";

/** ملفات صوتية مرفوعة في public/sounds/ (تُحمَّل عند أول استخدام، ويعمل الاحتياطي الاصطناعي حتى تكتمل). */
const SOUND_FILES = {
  ballisticImpact: "/sounds/ballistic-impact.mp3",
  ballisticLaunch: "/sounds/ballistic-launch.mp3",
  tankShellLaunch: "/sounds/tank-shell-launch.mp3",
} as const;

/**
 * Zero-latency procedural Web Audio engine for Rakan Motion Studio.
 * Routes both to speakers and to a MediaStreamAudioDestinationNode so exported
 * videos contain every synchronized sound effect and music fade.
 */
export class MotionAudio {
  private ctx: AudioContext | null = null;
  private master: GainNode | null = null;
  private monitor: GainNode | null = null;
  private recordDest: MediaStreamAudioDestinationNode | null = null;
  private noiseBuf: AudioBuffer | null = null;
  private musicNodes: AudioNode[] = [];
  private musicGain: GainNode | null = null;
  private musicTimer: number | null = null;
  private currentTrack: MusicTrackId | null = null;
  private muted = false;
  private fileBuffers = new Map<string, AudioBuffer>();
  private fileRequested = new Set<string>();

  ensure(): AudioContext | null {
    if (typeof window === "undefined") return null;
    if (!this.ctx) {
      const Ctx =
        window.AudioContext ??
        (window as unknown as { webkitAudioContext: typeof AudioContext })
          .webkitAudioContext;
      if (!Ctx) return null;
      this.ctx = new Ctx();
      this.master = this.ctx.createGain();
      this.master.gain.value = 0.85;

      this.monitor = this.ctx.createGain();
      this.monitor.gain.value = this.muted ? 0 : 1;
      this.master.connect(this.monitor);
      this.monitor.connect(this.ctx.destination);

      this.recordDest = this.ctx.createMediaStreamDestination();
      this.master.connect(this.recordDest);
    }
    if (this.ctx.state === "suspended") {
      void this.ctx.resume();
    }
    return this.ctx;
  }

  getRecordStream(): MediaStream | null {
    this.ensure();
    return this.recordDest?.stream ?? null;
  }

  setMuted(muted: boolean) {
    this.muted = muted;
    if (this.monitor && this.ctx) {
      this.monitor.gain.setTargetAtTime(muted ? 0 : 1, this.ctx.currentTime, 0.02);
    }
  }

  private getNoise(): AudioBuffer | null {
    const ctx = this.ensure();
    if (!ctx) return null;
    if (!this.noiseBuf) {
      const len = ctx.sampleRate * 2;
      const buf = ctx.createBuffer(1, len, ctx.sampleRate);
      const data = buf.getChannelData(0);
      let s = 918273;
      for (let i = 0; i < len; i++) {
        s = (Math.imul(s, 1664525) + 1013904223) >>> 0;
        data[i] = (s / 4294967296) * 2 - 1;
      }
      this.noiseBuf = buf;
    }
    return this.noiseBuf;
  }

  playFootstep(running = false) {
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const t = ctx.currentTime;
    const src = ctx.createBufferSource();
    src.buffer = noise;
    const filter = ctx.createBiquadFilter();
    filter.type = "bandpass";
    filter.frequency.value = running ? 320 : 240;
    filter.Q.value = 1.4;
    const gain = ctx.createGain();
    const peak = running ? 0.14 : 0.08;
    gain.gain.setValueAtTime(0.0001, t);
    gain.gain.exponentialRampToValueAtTime(peak, t + 0.012);
    gain.gain.exponentialRampToValueAtTime(0.0001, t + 0.09);
    src.connect(filter).connect(gain).connect(this.master);
    src.start(t, Math.random() * 0.8, 0.11);
  }

  playPunchOrKick(heavy = false) {
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const t = ctx.currentTime;
    // Whoosh + thud impact
    const osc = ctx.createOscillator();
    osc.type = "sine";
    osc.frequency.setValueAtTime(heavy ? 120 : 155, t);
    osc.frequency.exponentialRampToValueAtTime(38, t + 0.16);
    const og = ctx.createGain();
    og.gain.setValueAtTime(heavy ? 0.42 : 0.3, t);
    og.gain.exponentialRampToValueAtTime(0.0001, t + 0.19);
    osc.connect(og).connect(this.master);
    osc.start(t);
    osc.stop(t + 0.2);

    const src = ctx.createBufferSource();
    src.buffer = noise;
    const flt = ctx.createBiquadFilter();
    flt.type = "lowpass";
    flt.frequency.value = heavy ? 700 : 1100;
    const ng = ctx.createGain();
    ng.gain.setValueAtTime(heavy ? 0.32 : 0.22, t);
    ng.gain.exponentialRampToValueAtTime(0.0001, t + 0.14);
    src.connect(flt).connect(ng).connect(this.master);
    src.start(t, 0.1, 0.16);
  }

  playGunshot(heavy = false) {
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const t = ctx.currentTime;
    const src = ctx.createBufferSource();
    src.buffer = noise;
    const flt = ctx.createBiquadFilter();
    flt.type = "bandpass";
    flt.frequency.setValueAtTime(heavy ? 800 : 1650, t);
    flt.frequency.exponentialRampToValueAtTime(160, t + 0.22);
    flt.Q.value = 0.7;
    const g = ctx.createGain();
    g.gain.setValueAtTime(heavy ? 0.55 : 0.42, t);
    g.gain.exponentialRampToValueAtTime(0.0001, t + (heavy ? 0.28 : 0.18));
    src.connect(flt).connect(g).connect(this.master);
    src.start(t, Math.random() * 0.5, 0.32);

    const thump = ctx.createOscillator();
    thump.frequency.setValueAtTime(heavy ? 110 : 170, t);
    thump.frequency.exponentialRampToValueAtTime(42, t + 0.12);
    const tg = ctx.createGain();
    tg.gain.setValueAtTime(heavy ? 0.45 : 0.25, t);
    tg.gain.exponentialRampToValueAtTime(0.0001, t + 0.15);
    thump.connect(tg).connect(this.master);
    thump.start(t);
    thump.stop(t + 0.16);
  }

  playCannon() {
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const t = ctx.currentTime;
    const sub = ctx.createOscillator();
    sub.type = "sine";
    sub.frequency.setValueAtTime(84, t);
    sub.frequency.exponentialRampToValueAtTime(28, t + 0.55);
    const sg = ctx.createGain();
    sg.gain.setValueAtTime(0.001, t);
    sg.gain.exponentialRampToValueAtTime(0.85, t + 0.015);
    sg.gain.exponentialRampToValueAtTime(0.0001, t + 0.72);
    sub.connect(sg).connect(this.master);
    sub.start(t);
    sub.stop(t + 0.75);

    const blast = ctx.createBufferSource();
    blast.buffer = noise;
    const flt = ctx.createBiquadFilter();
    flt.type = "lowpass";
    flt.frequency.setValueAtTime(1400, t);
    flt.frequency.exponentialRampToValueAtTime(120, t + 0.65);
    const bg = ctx.createGain();
    bg.gain.setValueAtTime(0.75, t);
    bg.gain.exponentialRampToValueAtTime(0.0001, t + 0.7);
    blast.connect(flt).connect(bg).connect(this.master);
    blast.start(t, 0, 0.75);
  }

  playMissileLaunch(dur = 1.2) {
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const t = ctx.currentTime;
    const src = ctx.createBufferSource();
    src.buffer = noise;
    src.loop = true;
    const flt = ctx.createBiquadFilter();
    flt.type = "bandpass";
    flt.frequency.setValueAtTime(420, t);
    flt.frequency.exponentialRampToValueAtTime(1650, t + dur * 0.45);
    flt.frequency.exponentialRampToValueAtTime(520, t + dur);
    flt.Q.value = 1.1;
    const g = ctx.createGain();
    g.gain.setValueAtTime(0.001, t);
    g.gain.exponentialRampToValueAtTime(0.45, t + 0.12);
    g.gain.exponentialRampToValueAtTime(0.0001, t + dur);
    src.connect(flt).connect(g).connect(this.master);
    src.start(t);
    src.stop(t + dur + 0.05);
  }

  /** تحميل ملف صوتي مرة واحدة فقط. فشل التحميل يبقي الاحتياطي الاصطناعي. */
  private loadFile(url: string): void {
    const ctx = this.ctx;
    if (!ctx || this.fileRequested.has(url)) return;
    this.fileRequested.add(url);
    fetch(url)
      .then((r) => (r.ok ? r.arrayBuffer() : Promise.reject(new Error(String(r.status)))))
      .then((ab) => ctx.decodeAudioData(ab))
      .then((buf) => this.fileBuffers.set(url, buf))
      .catch(() => {
        /* يبقى الاحتياطي الاصطناعي. */
      });
  }

  /** يشغّل ملفاً إن كان محمّلاً، ويُرجع false إن لم يكن كذلك (فيعمل الاحتياطي). */
  private playFile(url: string, volume: number): boolean {
    const ctx = this.ensure();
    if (!ctx || !this.master) return false;
    const buf = this.fileBuffers.get(url);
    if (!buf) {
      this.loadFile(url);
      return false;
    }
    const src = ctx.createBufferSource();
    src.buffer = buf;
    const g = ctx.createGain();
    g.gain.value = volume;
    src.connect(g).connect(this.master);
    src.start();
    return true;
  }

  /** صوت الإطلاق لكل نوع سلاح. */
  playLaunch(kind: LaunchKind, dur = 1.2) {
    if (kind === "ballistic" && this.playFile(SOUND_FILES.ballisticLaunch, 0.9)) return;
    if (kind === "shell" && this.playFile(SOUND_FILES.tankShellLaunch, 0.9)) return;
    if (kind === "shell") {
      this.playCannon();
      return;
    }
    this.playMissileLaunch(dur);
  }

  /**
   * صوت الارتطام لكل نوع سلاح. كل نوع له معاملات مختلفة في الاحتياطي الاصطناعي:
   * الطول، والتردد المنخفض (الثقل)، والضوضاء (الحدّة).
   */
  playExplosion(kind: ImpactKind = "generic") {
    if (kind === "ballistic" && this.playFile(SOUND_FILES.ballisticImpact, 1.0)) return;
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const p = BOOM_PROFILES[kind];
    const t = ctx.currentTime;
    const sub = ctx.createOscillator();
    sub.type = "sine";
    sub.frequency.setValueAtTime(p.subFrom, t);
    sub.frequency.exponentialRampToValueAtTime(p.subTo, t + p.dur * 0.8);
    const sg = ctx.createGain();
    sg.gain.setValueAtTime(0.001, t);
    sg.gain.exponentialRampToValueAtTime(p.subGain, t + 0.025);
    sg.gain.exponentialRampToValueAtTime(0.0001, t + p.dur);
    sub.connect(sg).connect(this.master);
    sub.start(t);
    sub.stop(t + p.dur + 0.05);

    const rumble = ctx.createBufferSource();
    rumble.buffer = noise;
    const flt = ctx.createBiquadFilter();
    flt.type = "lowpass";
    flt.frequency.setValueAtTime(p.cutFrom, t);
    flt.frequency.exponentialRampToValueAtTime(p.cutTo, t + p.dur * 0.95);
    const rg = ctx.createGain();
    rg.gain.setValueAtTime(p.noiseGain, t);
    rg.gain.exponentialRampToValueAtTime(0.0001, t + p.dur + 0.1);
    rumble.connect(flt).connect(rg).connect(this.master);
    rumble.start(t, 0, p.dur + 0.15);
  }

  playGlassShatter() {
    const ctx = this.ensure();
    const noise = this.getNoise();
    if (!ctx || !noise || !this.master) return;
    const t = ctx.currentTime;
    const freqs = [2400, 3250, 4120, 5180, 6200, 3780];
    freqs.forEach((f, idx) => {
      const osc = ctx.createOscillator();
      osc.type = "triangle";
      const start = t + idx * 0.018;
      osc.frequency.setValueAtTime(f, start);
      osc.frequency.exponentialRampToValueAtTime(f * 0.72, start + 0.24);
      const g = ctx.createGain();
      g.gain.setValueAtTime(0.11, start);
      g.gain.exponentialRampToValueAtTime(0.0001, start + 0.26);
      osc.connect(g).connect(this.master!);
      osc.start(start);
      osc.stop(start + 0.28);
    });
    const burst = ctx.createBufferSource();
    burst.buffer = noise;
    const hp = ctx.createBiquadFilter();
    hp.type = "highpass";
    hp.frequency.value = 2600;
    const bg = ctx.createGain();
    bg.gain.setValueAtTime(0.28, t);
    bg.gain.exponentialRampToValueAtTime(0.0001, t + 0.35);
    burst.connect(hp).connect(bg).connect(this.master);
    burst.start(t, 0.2, 0.38);
  }

  setMusic(track: MusicTrackId, volume = 0.45, fade = 1.2) {
    const ctx = this.ensure();
    if (!ctx || !this.master) return;
    if (track === "silence") {
      this.stopMusic(fade);
      return;
    }
    if (this.currentTrack === track && this.musicGain) {
      this.musicGain.gain.setTargetAtTime(volume, ctx.currentTime, Math.max(0.1, fade * 0.4));
      return;
    }
    this.stopMusic(0.35);
    this.currentTrack = track;
    const t = ctx.currentTime;
    const bus = ctx.createGain();
    bus.gain.setValueAtTime(0.0001, t);
    bus.gain.exponentialRampToValueAtTime(Math.max(0.001, volume), t + Math.max(0.15, fade));
    bus.connect(this.master);
    this.musicGain = bus;

    const nodes: AudioNode[] = [bus];
    const noise = this.getNoise();

    if (track === "desert_wind" || track === "city_rain") {
      if (noise) {
        const src = ctx.createBufferSource();
        src.buffer = noise;
        src.loop = true;
        const flt = ctx.createBiquadFilter();
        flt.type = track === "city_rain" ? "highpass" : "bandpass";
        flt.frequency.value = track === "city_rain" ? 1800 : 380;
        flt.Q.value = 0.6;
        const g = ctx.createGain();
        g.gain.value = track === "city_rain" ? 0.26 : 0.42;
        src.connect(flt).connect(g).connect(bus);
        src.start(t);
        nodes.push(src, flt, g);
      }
    } else if (track === "epic_tension") {
      [55, 82.41, 110.3].forEach((freq, idx) => {
        const osc = ctx.createOscillator();
        osc.type = idx === 1 ? "triangle" : "sine";
        osc.frequency.value = freq;
        const g = ctx.createGain();
        g.gain.value = idx === 0 ? 0.34 : 0.16;
        osc.connect(g).connect(bus);
        osc.start(t);
        nodes.push(osc, g);
      });
    } else if (track === "war_drums") {
      const pad = ctx.createOscillator();
      pad.type = "sawtooth";
      pad.frequency.value = 65.41;
      const lp = ctx.createBiquadFilter();
      lp.type = "lowpass";
      lp.frequency.value = 180;
      const pg = ctx.createGain();
      pg.gain.value = 0.24;
      pad.connect(lp).connect(pg).connect(bus);
      pad.start(t);
      nodes.push(pad, lp, pg);
      let beat = 0;
      this.musicTimer = window.setInterval(() => {
        if (!this.ctx || !this.musicGain) return;
        const now = this.ctx.currentTime;
        const drum = this.ctx.createOscillator();
        drum.frequency.setValueAtTime(beat % 2 === 0 ? 92 : 124, now);
        drum.frequency.exponentialRampToValueAtTime(36, now + 0.18);
        const dg = this.ctx.createGain();
        dg.gain.setValueAtTime(beat % 4 === 0 ? 0.52 : 0.32, now);
        dg.gain.exponentialRampToValueAtTime(0.0001, now + 0.24);
        drum.connect(dg).connect(this.musicGain);
        drum.start(now);
        drum.stop(now + 0.25);
        beat++;
      }, 420);
    } else if (track === "emotional_piano") {
      const scale = [220, 261.63, 293.66, 329.63, 392, 329.63, 293.66, 246.94];
      let step = 0;
      const strike = () => {
        if (!this.ctx || !this.musicGain) return;
        const now = this.ctx.currentTime;
        const osc = this.ctx.createOscillator();
        osc.type = "triangle";
        osc.frequency.value = scale[step % scale.length];
        const g = this.ctx.createGain();
        g.gain.setValueAtTime(0.001, now);
        g.gain.exponentialRampToValueAtTime(0.24, now + 0.03);
        g.gain.exponentialRampToValueAtTime(0.0001, now + 1.45);
        osc.connect(g).connect(this.musicGain);
        osc.start(now);
        osc.stop(now + 1.5);
        step++;
      };
      strike();
      this.musicTimer = window.setInterval(strike, 1150);
    } else {
      this.buildExtraTrack(track, ctx, bus, nodes, t);
    }

    this.musicNodes = nodes;
  }

  /** Eight procedural beds added in v5. Sustained voices go to `nodes`; rhythmic notes use one interval. */
  private buildExtraTrack(track: MusicTrackId, ctx: AudioContext, bus: GainNode, nodes: AudioNode[], t: number) {
    const tone = (freq: number, type: OscillatorType, gain: number, dest: AudioNode = bus) => {
      const osc = ctx.createOscillator();
      osc.type = type;
      osc.frequency.value = freq;
      const g = ctx.createGain();
      g.gain.value = gain;
      osc.connect(g).connect(dest);
      osc.start(t);
      nodes.push(osc, g);
      return osc;
    };
    const pluck = (freq: number, type: OscillatorType, peak: number, decay: number) => {
      if (!this.ctx || !this.musicGain) return;
      const now = this.ctx.currentTime;
      const osc = this.ctx.createOscillator();
      osc.type = type;
      osc.frequency.value = freq;
      const g = this.ctx.createGain();
      g.gain.setValueAtTime(0.0001, now);
      g.gain.exponentialRampToValueAtTime(peak, now + 0.012);
      g.gain.exponentialRampToValueAtTime(0.0001, now + decay);
      osc.connect(g).connect(this.musicGain);
      osc.start(now);
      osc.stop(now + decay + 0.05);
    };
    const hiss = (type: BiquadFilterType, freq: number, gain: number) => {
      const noise = this.getNoise();
      if (!noise) return;
      const src = ctx.createBufferSource();
      src.buffer = noise;
      src.loop = true;
      const f = ctx.createBiquadFilter();
      f.type = type;
      f.frequency.value = freq;
      const g = ctx.createGain();
      g.gain.value = gain;
      src.connect(f).connect(g).connect(bus);
      src.start(t);
      nodes.push(src, f, g);
    };
    let step = 0;
    if (track === "heroic_brass") {
      const lp = ctx.createBiquadFilter();
      lp.type = "lowpass";
      lp.frequency.value = 950;
      lp.connect(bus);
      nodes.push(lp);
      [130.81, 196, 261.63, 329.63].forEach((f, i) => tone(f, "sawtooth", i === 0 ? 0.16 : 0.09, lp));
      this.musicTimer = window.setInterval(() => {
        pluck(step % 4 === 0 ? 65.41 : 98, "sine", step % 4 === 0 ? 0.5 : 0.28, 0.5);
        step++;
      }, 800);
    } else if (track === "mystery_drone") {
      tone(73.42, "sine", 0.32);
      tone(74.2, "sine", 0.26);
      tone(110.6, "triangle", 0.08);
      this.musicTimer = window.setInterval(() => {
        pluck([587.33, 622.25, 739.99, 554.37][step % 4], "sine", 0.07, 2.4);
        step++;
      }, 2600);
    } else if (track === "oud_melody") {
      tone(73.42, "sine", 0.2);
      const scale = [146.83, 155.56, 185, 196, 220, 233.08, 261.63, 293.66];
      const pattern = [0, 2, 3, 2, 1, 0, 4, 3, 5, 4, 3, 2, 1, 2, 0, 0];
      this.musicTimer = window.setInterval(() => {
        pluck(scale[pattern[step % pattern.length]], "triangle", 0.3, 0.55);
        if (step % 4 === 0) pluck(73.42, "sawtooth", 0.1, 0.7);
        step++;
      }, 330);
    } else if (track === "heartbeat") {
      tone(41.2, "sine", 0.14);
      this.musicTimer = window.setInterval(() => {
        pluck(58, "sine", 0.7, 0.2);
        window.setTimeout(() => pluck(50, "sine", 0.5, 0.24), 190);
      }, 920);
    } else if (track === "market_ambience") {
      hiss("bandpass", 620, 0.3);
      this.musicTimer = window.setInterval(() => {
        pluck(260 + ((step * 97) % 240), "triangle", 0.035, 0.22);
        step++;
      }, 310);
    } else if (track === "night_crickets") {
      hiss("lowpass", 240, 0.16);
      this.musicTimer = window.setInterval(() => {
        for (let i = 0; i < 5; i++) window.setTimeout(() => pluck(4150 + (step % 3) * 180, "sine", 0.03, 0.045), i * 42);
        step++;
      }, 780);
    } else if (track === "sad_strings") {
      [110, 130.81, 164.81, 220].forEach((f, i) => {
        const osc = tone(f, i % 2 ? "triangle" : "sine", 0.13);
        const lfo = ctx.createOscillator();
        lfo.frequency.value = 4.6 + i * 0.3;
        const depth = ctx.createGain();
        depth.gain.value = f * 0.006;
        lfo.connect(depth).connect(osc.frequency);
        lfo.start(t);
        nodes.push(lfo, depth);
      });
      this.musicTimer = window.setInterval(() => {
        pluck([440, 392, 349.23, 329.63][step % 4], "sine", 0.09, 2.6);
        step++;
      }, 2800);
    } else if (track === "tech_pulse") {
      tone(55, "sine", 0.2);
      const arp = [220, 277.18, 329.63, 440, 329.63, 277.18];
      this.musicTimer = window.setInterval(() => {
        pluck(arp[step % arp.length], "square", 0.045, 0.16);
        if (step % 4 === 0) pluck(62, "sine", 0.4, 0.16);
        step++;
      }, 150);
    }
  }

  stopMusic(fade = 0.4) {
    this.currentTrack = null;
    if (this.musicTimer !== null) {
      window.clearInterval(this.musicTimer);
      this.musicTimer = null;
    }
    const oldGain = this.musicGain;
    const oldNodes = this.musicNodes;
    this.musicGain = null;
    this.musicNodes = [];
    if (oldGain && this.ctx) {
      const t = this.ctx.currentTime;
      oldGain.gain.cancelScheduledValues(t);
      oldGain.gain.setValueAtTime(Math.max(0.0001, oldGain.gain.value), t);
      oldGain.gain.exponentialRampToValueAtTime(0.0001, t + Math.max(0.08, fade));
      window.setTimeout(() => {
        oldNodes.forEach((n) => {
          try {
            if ("stop" in n && typeof (n as AudioScheduledSourceNode).stop === "function") {
              (n as AudioScheduledSourceNode).stop();
            }
            n.disconnect();
          } catch {
            // already stopped
          }
        });
      }, Math.ceil((fade + 0.15) * 1000));
    }
  }

  dispose() {
    this.stopMusic(0.05);
    if (this.ctx && this.ctx.state !== "closed") {
      void this.ctx.close();
    }
    this.ctx = null;
  }
}
