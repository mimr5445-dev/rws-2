#!/usr/bin/env node
/**
 * ATLAS app icon: a shaded wireframe globe with a director's gold marker.
 * Pure JS PNG writer so the build never depends on an image toolchain.
 *
 * Output: android/atlas/res/drawable/app_icon.png (192 x 192, RGBA)
 */
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, "../..");
const out = path.join(repo, "android/atlas/res/drawable/app_icon.png");

const SIZE = 192;
const SS = 4; // supersampling
const W = SIZE * SS;

const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
const mix = (a, b, t) => a + (b - a) * t;

function shade(x, y) {
  // x, y in [0,1)
  const cx = 0.5, cy = 0.5;
  const px = x - cx, py = y - cy;

  // rounded-square mask
  const r = 0.235;
  const qx = Math.abs(px) - (0.5 - r);
  const qy = Math.abs(py) - (0.5 - r);
  const dist = Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r;
  if (dist > 0) return [0, 0, 0, 0];
  const edge = clamp(-dist * 90, 0, 1);

  // body gradient
  const g = clamp(0.5 + (py * 1.1 + px * 0.2), 0, 1);
  let R = mix(0.055, 0.020, g);
  let G = mix(0.085, 0.035, g);
  let B = mix(0.135, 0.070, g);

  // globe
  const gr = 0.335;
  const d = Math.hypot(px, py);
  if (d < gr) {
    const nz = Math.sqrt(Math.max(0, gr * gr - d * d)) / gr;
    const lon = Math.atan2(px, nz) * 180 / Math.PI;
    const lat = Math.asin(clamp(-py / gr, -1, 1)) * 180 / Math.PI;
    const lit = 0.35 + 0.65 * clamp(nz * 0.9 + 0.2, 0, 1);
    R = mix(0.06, 0.20, lit);
    G = mix(0.16, 0.42, lit);
    B = mix(0.30, 0.62, lit);
    // graticule
    const latLine = Math.abs(((lat % 30) + 30) % 30 - 0) < 1.6 || Math.abs(((lat % 30) + 30) % 30 - 30) < 1.6;
    const lonW = 1.6 / Math.max(0.25, Math.cos(lat * Math.PI / 180));
    const lonLine = Math.abs(((lon % 30) + 30) % 30) < lonW || Math.abs(((lon % 30) + 30) % 30 - 30) < lonW;
    if (latLine || lonLine) {
      R = mix(R, 0.45, 0.55 * lit);
      G = mix(G, 0.72, 0.55 * lit);
      B = mix(B, 0.95, 0.55 * lit);
    }
    // gold director marker over Arabia (lat 15, lon 44)
    const mDist = Math.hypot((lat - 15) * 1.0, ((lon - 44) * Math.cos(15 * Math.PI / 180)) * 1.0) / 34;
    if (d < gr * 0.99 && mDist < 0.16 && nz > 0.15) {
      const k = 1 - mDist / 0.16;
      R = mix(R, 0.98, clamp(k * 2.2, 0, 1));
      G = mix(G, 0.72, clamp(k * 2.2, 0, 1));
      B = mix(B, 0.32, clamp(k * 2.2, 0, 1));
    }
    // limb glow
    const limb = 1 - nz;
    R += 0.06 * Math.pow(limb, 3);
    G += 0.14 * Math.pow(limb, 3);
    B += 0.30 * Math.pow(limb, 3);
  } else if (d < gr + 0.030) {
    // thin atmospheric ring
    const k = 1 - (d - gr) / 0.030;
    R = mix(R, 0.30, 0.55 * k);
    G = mix(G, 0.58, 0.55 * k);
    B = mix(B, 1.00, 0.55 * k);
  }

  // orbit ring
  const orbA = 0.30;
  const ox = px, oy = py * 1.0;
  const rot = 0.42;
  const rx = ox * Math.cos(rot) - oy * Math.sin(rot);
  const ry = ox * Math.sin(rot) + oy * Math.cos(rot);
  const er = Math.hypot(rx / 0.455, ry / 0.13) - 1;
  if (Math.abs(er) < 0.055 && d > gr * 0.96) {
    const k = 1 - Math.abs(er) / 0.055;
    R = mix(R, 0.95, 0.85 * k * orbA * 2);
    G = mix(G, 0.70, 0.85 * k * orbA * 2);
    B = mix(B, 0.36, 0.85 * k * orbA * 2);
  }

  return [clamp(R, 0, 1), clamp(G, 0, 1), clamp(B, 0, 1), edge];
}

const raw = Buffer.alloc(W * (W * 4 + 1));
for (let y = 0; y < W; y++) {
  raw[y * (W * 4 + 1)] = 0;
  for (let x = 0; x < W; x++) {
    const [r, g, b, a] = shade((x + 0.5) / W, (y + 0.5) / W);
    const o = y * (W * 4 + 1) + 1 + x * 4;
    raw[o] = Math.round(Math.pow(r, 1 / 2.2) * 255);
    raw[o + 1] = Math.round(Math.pow(g, 1 / 2.2) * 255);
    raw[o + 2] = Math.round(Math.pow(b, 1 / 2.2) * 255);
    raw[o + 3] = Math.round(a * 255);
  }
}

// box downsample to SIZE
const outRaw = Buffer.alloc(SIZE * (SIZE * 4 + 1));
for (let y = 0; y < SIZE; y++) {
  outRaw[y * (SIZE * 4 + 1)] = 0;
  for (let x = 0; x < SIZE; x++) {
    let r = 0, g = 0, b = 0, a = 0;
    for (let sy = 0; sy < SS; sy++) {
      for (let sx = 0; sx < SS; sx++) {
        const o = (y * SS + sy) * (W * 4 + 1) + 1 + (x * SS + sx) * 4;
        r += raw[o]; g += raw[o + 1]; b += raw[o + 2]; a += raw[o + 3];
      }
    }
    const n = SS * SS;
    const o = y * (SIZE * 4 + 1) + 1 + x * 4;
    outRaw[o] = Math.round(r / n);
    outRaw[o + 1] = Math.round(g / n);
    outRaw[o + 2] = Math.round(b / n);
    outRaw[o + 3] = Math.round(a / n);
  }
}

function crc32(buf) {
  const t = [];
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c >>> 0;
  }
  let crc = 0xffffffff;
  for (const b of buf) crc = t[(crc ^ b) & 255] ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}
function chunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type), data]);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
const ihdr = Buffer.alloc(13);
ihdr.writeUInt32BE(SIZE, 0);
ihdr.writeUInt32BE(SIZE, 4);
ihdr[8] = 8;
ihdr[9] = 6;
fs.mkdirSync(path.dirname(out), { recursive: true });
fs.writeFileSync(out, Buffer.concat([
  Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
  chunk("IHDR", ihdr),
  chunk("IDAT", zlib.deflateSync(outRaw, { level: 9 })),
  chunk("IEND", Buffer.alloc(0)),
]));
console.log("app_icon.png", fs.statSync(out).size, "bytes");
