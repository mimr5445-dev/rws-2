#!/usr/bin/env node
/**
 * ATLAS asset pipeline · 3D unit asset
 *
 * Emits a standards-compliant binary glTF 2.0 (.glb) main battle tank:
 *   - real indexed triangle meshes (no billboards, no sprites)
 *   - three PBR materials (paint / rubber track / gun steel)
 *   - two articulated nodes (hull, turret) so the turret can traverse at runtime
 *   - metres, Y-up, +Z forward, base of the tracks at y = 0
 *
 * Output: android/atlas/assets/tank.glb
 * Usage : node tools/atlas/build-tank.mjs
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, "../..");
const out = path.join(repo, "android/atlas/assets/tank.glb");

// ---------------------------------------------------------------- geometry --
class Builder {
  constructor() {
    this.pos = [];
    this.nrm = [];
    this.idx = [];
  }
  get count() {
    return this.pos.length / 3;
  }
  vert(p, n) {
    this.pos.push(p[0], p[1], p[2]);
    this.nrm.push(n[0], n[1], n[2]);
    return this.count - 1;
  }
  tri(a, b, c) {
    this.idx.push(a, b, c);
  }
  quad(a, b, c, d) {
    this.tri(a, b, c);
    this.tri(a, c, d);
  }
}

const sub = (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
const cross = (a, b) => [
  a[1] * b[2] - a[2] * b[1],
  a[2] * b[0] - a[0] * b[2],
  a[0] * b[1] - a[1] * b[0],
];
const norm = (a) => {
  const l = Math.hypot(a[0], a[1], a[2]) || 1;
  return [a[0] / l, a[1] / l, a[2] / l];
};

/** Axis-aligned box, flat-shaded, outwards winding. */
function box(b, cx, cy, cz, sx, sy, sz) {
  const x0 = cx - sx / 2, x1 = cx + sx / 2;
  const y0 = cy - sy / 2, y1 = cy + sy / 2;
  const z0 = cz - sz / 2, z1 = cz + sz / 2;
  const faces = [
    { n: [0, 0, 1], v: [[x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1]] },
    { n: [0, 0, -1], v: [[x1, y0, z0], [x0, y0, z0], [x0, y1, z0], [x1, y1, z0]] },
    { n: [1, 0, 0], v: [[x1, y0, z1], [x1, y0, z0], [x1, y1, z0], [x1, y1, z1]] },
    { n: [-1, 0, 0], v: [[x0, y0, z0], [x0, y0, z1], [x0, y1, z1], [x0, y1, z0]] },
    { n: [0, 1, 0], v: [[x0, y1, z1], [x1, y1, z1], [x1, y1, z0], [x0, y1, z0]] },
    { n: [0, -1, 0], v: [[x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1]] },
  ];
  for (const f of faces) {
    const i0 = b.vert(f.v[0], f.n);
    const i1 = b.vert(f.v[1], f.n);
    const i2 = b.vert(f.v[2], f.n);
    const i3 = b.vert(f.v[3], f.n);
    b.quad(i0, i1, i2, i3);
  }
}

/** Convex wedge: a box whose top face is smaller, used for sloped armour. */
function wedge(b, cx, cy, cz, sx, sy, sz, slope) {
  const x0 = cx - sx / 2, x1 = cx + sx / 2;
  const y0 = cy - sy / 2, y1 = cy + sy / 2;
  const z0 = cz - sz / 2, z1 = cz + sz / 2;
  const xa = cx - (sx / 2) * (1 - slope), xb = cx + (sx / 2) * (1 - slope);
  const za = cz - (sz / 2) * (1 - slope), zb = cz + (sz / 2) * (1 - slope);
  const bottom = [[x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1]];
  const top = [[xa, y1, za], [xb, y1, za], [xb, y1, zb], [xa, y1, zb]];
  const face = (v, outward) => {
    const n = norm(cross(sub(v[1], v[0]), sub(v[2], v[0])));
    const flip = n[0] * outward[0] + n[1] * outward[1] + n[2] * outward[2] < 0;
    const nf = flip ? [-n[0], -n[1], -n[2]] : n;
    const ids = v.map((p) => b.vert(p, nf));
    if (flip) b.quad(ids[0], ids[3], ids[2], ids[1]);
    else b.quad(ids[0], ids[1], ids[2], ids[3]);
  };
  face(bottom, [0, -1, 0]);
  face(top, [0, 1, 0]);
  for (let i = 0; i < 4; i++) {
    const j = (i + 1) % 4;
    const v = [bottom[i], bottom[j], top[j], top[i]];
    const mid = [
      (bottom[i][0] + bottom[j][0]) / 2 - cx,
      (bottom[i][1] + bottom[j][1]) / 2 - cy,
      (bottom[i][2] + bottom[j][2]) / 2 - cz,
    ];
    face(v, [mid[0] || 0.001, 0, mid[2] || 0.001]);
  }
}

/** Capped cylinder along an axis ('x' | 'y' | 'z'). */
function cylinder(b, cx, cy, cz, radius, length, axis, segments = 20) {
  const half = length / 2;
  const point = (t, u) => {
    const c = Math.cos((t / segments) * Math.PI * 2);
    const s = Math.sin((t / segments) * Math.PI * 2);
    if (axis === "x") return [cx + u * half, cy + radius * c, cz + radius * s];
    if (axis === "z") return [cx + radius * c, cy + radius * s, cz + u * half];
    return [cx + radius * c, cy + u * half, cz + radius * s];
  };
  const axisVec = axis === "x" ? [1, 0, 0] : axis === "z" ? [0, 0, 1] : [0, 1, 0];
  for (let i = 0; i < segments; i++) {
    const a0 = point(i, -1), a1 = point(i, 1), b0 = point(i + 1, -1), b1 = point(i + 1, 1);
    const mid = [
      (a0[0] + a1[0] + b0[0] + b1[0]) / 4 - cx,
      (a0[1] + a1[1] + b0[1] + b1[1]) / 4 - cy,
      (a0[2] + a1[2] + b0[2] + b1[2]) / 4 - cz,
    ];
    const n = norm(mid);
    const i0 = b.vert(a0, n), i1 = b.vert(b0, n), i2 = b.vert(b1, n), i3 = b.vert(a1, n);
    b.quad(i0, i1, i2, i3);
  }
  for (const u of [-1, 1]) {
    const n = [axisVec[0] * u, axisVec[1] * u, axisVec[2] * u];
    const centre = b.vert([cx + axisVec[0] * half * u, cy + axisVec[1] * half * u, cz + axisVec[2] * half * u], n);
    const ring = [];
    for (let i = 0; i <= segments; i++) ring.push(b.vert(point(i, u), n));
    for (let i = 0; i < segments; i++) {
      if (u > 0) b.tri(centre, ring[i], ring[i + 1]);
      else b.tri(centre, ring[i + 1], ring[i]);
    }
  }
}

// ------------------------------------------------------------------- parts --
const PAINT = 0, TRACK = 1, STEEL = 2;

// Hull node — origin at the centre of the tracks, base at y = 0.
const hullPaint = new Builder();
const hullTrack = new Builder();
const hullSteel = new Builder();

// running gear
for (const side of [-1, 1]) {
  const x = side * 1.32;
  box(hullTrack, x, 0.52, 0, 0.62, 0.92, 6.5);
  for (let i = 0; i < 6; i++) {
    const z = -2.45 + i * 0.98;
    cylinder(hullSteel, x + side * 0.32, 0.46, z, 0.4, 0.16, "x", 16);
  }
  box(hullPaint, x, 1.02, 0, 0.7, 0.22, 6.3); // side skirt
}
// hull body
box(hullPaint, 0, 1.12, -0.1, 2.5, 0.72, 5.9);
wedge(hullPaint, 0, 1.44, 2.62, 2.5, 0.62, 1.1, 0.42); // glacis
box(hullPaint, 0, 1.5, -2.72, 2.3, 0.5, 0.9);           // rear plate
box(hullTrack, 0, 1.62, -2.2, 1.7, 0.16, 1.0);          // engine deck
box(hullSteel, 0, 0.98, 3.2, 2.2, 0.3, 0.3);            // tow hooks / bar
for (const side of [-1, 1]) {
  cylinder(hullSteel, side * 0.95, 1.12, 2.9, 0.16, 0.5, "z", 12); // headlamps
}
// one static crew machine-gun on the hull roof
cylinder(hullSteel, -0.62, 1.62, 0.55, 0.075, 0.55, "y", 12);

// Turret node — local origin at the traverse ring, so a Y rotation traverses it.
const turretPaint = new Builder();
const turretSteel = new Builder();
wedge(turretPaint, 0, 0.42, 0, 2.15, 0.84, 3.0, 0.5);
box(turretPaint, 0, 0.9, -1.05, 1.5, 0.5, 0.7);        // bustle rack
cylinder(turretSteel, 0.55, 0.95, -0.55, 0.3, 0.16, "y", 16); // commander hatch
cylinder(turretSteel, -0.45, 0.95, 0.2, 0.26, 0.14, "y", 16); // loader hatch
// gun: mantlet + barrel + muzzle brake
box(turretSteel, 0, 0.46, 1.5, 0.62, 0.5, 0.5);
cylinder(turretSteel, 0, 0.46, 3.6, 0.105, 3.8, "z", 18);
cylinder(turretSteel, 0, 0.46, 5.35, 0.16, 0.5, "z", 18);
// antenna
cylinder(turretSteel, -0.92, 1.55, -1.1, 0.02, 2.2, "y", 6);

// --------------------------------------------------------------- glb build --
const buffer = [];
let byteLength = 0;
const views = [];
const accessors = [];

function align(n) {
  while (byteLength % n !== 0) { buffer.push(0); byteLength++; }
}

function pushView(bytes, target) {
  align(4);
  const view = { buffer: 0, byteOffset: byteLength, byteLength: bytes.length };
  if (target) view.target = target;
  views.push(view);
  for (const b of bytes) { buffer.push(b); byteLength++; }
  return views.length - 1;
}

function floatView(values) {
  const bytes = new Uint8Array(values.length * 4);
  const dv = new DataView(bytes.buffer);
  values.forEach((v, i) => dv.setFloat32(i * 4, v, true));
  return pushView(bytes, 34962);
}

function indexView(values) {
  const bytes = new Uint8Array(values.length * 2);
  const dv = new DataView(bytes.buffer);
  values.forEach((v, i) => dv.setUint16(i * 2, v, true));
  return pushView(bytes, 34963);
}

function addAccessor(view, componentType, count, type, min, max) {
  const a = { bufferView: view, componentType, count, type };
  if (min) { a.min = min; a.max = max; }
  accessors.push(a);
  return accessors.length - 1;
}

const primitives = []; // { p, n, i, material }

function addPrimitive(builder, material) {
  if (!builder.count) return null;
  const positions = builder.pos;
  const min = [Infinity, Infinity, Infinity];
  const max = [-Infinity, -Infinity, -Infinity];
  for (let i = 0; i < positions.length; i += 3) {
    for (let k = 0; k < 3; k++) {
      min[k] = Math.min(min[k], positions[i + k]);
      max[k] = Math.max(max[k], positions[i + k]);
    }
  }
  const p = addAccessor(floatView(positions), 5126, builder.count, "VEC3", min, max);
  const n = addAccessor(floatView(builder.nrm), 5126, builder.count, "VEC3");
  const i = addAccessor(indexView(builder.idx), 5123, builder.idx.length, "SCALAR");
  const prim = { attributes: { POSITION: p, NORMAL: n }, indices: i, material };
  primitives.push(prim);
  return prim;
}

const hullPrimitives = [];
const turretPrimitives = [];
for (const [builder, material] of [
  [hullPaint, PAINT],
  [hullTrack, TRACK],
  [hullSteel, STEEL],
]) {
  const prim = addPrimitive(builder, material);
  if (prim) hullPrimitives.push(prim);
}
for (const [builder, material] of [
  [turretPaint, PAINT],
  [turretSteel, STEEL],
]) {
  const prim = addPrimitive(builder, material);
  if (prim) turretPrimitives.push(prim);
}

const gltf = {
  asset: { version: "2.0", generator: "ATLAS asset pipeline (tools/atlas/build-tank.mjs)" },
  scene: 0,
  scenes: [{ name: "tank", nodes: [0] }],
  nodes: [
    { name: "tank", children: [1, 2] },
    { name: "hull", mesh: 0 },
    { name: "turret", mesh: 1, translation: [0, 1.58, -0.15] },
  ],
  meshes: [
    { name: "hull", primitives: hullPrimitives },
    { name: "turret", primitives: turretPrimitives },
  ],
  materials: [
    { name: "paint", pbrMetallicRoughness: { baseColorFactor: [0.23, 0.28, 0.17, 1], metallicFactor: 0.45, roughnessFactor: 0.6 }, doubleSided: false },
    { name: "track", pbrMetallicRoughness: { baseColorFactor: [0.11, 0.11, 0.115, 1], metallicFactor: 0.25, roughnessFactor: 0.92 }, doubleSided: false },
    { name: "steel", pbrMetallicRoughness: { baseColorFactor: [0.34, 0.35, 0.33, 1], metallicFactor: 0.85, roughnessFactor: 0.4 }, doubleSided: false },
  ],
  accessors,
  bufferViews: views,
  buffers: [{ byteLength: 0 }],
  extras: { unit: "metres", forward: "+Z", up: "+Y", class: "main-battle-tank", articulation: ["turret"] },
};

align(4);
const binary = Buffer.from(buffer);
gltf.buffers[0].byteLength = binary.length;

let json = Buffer.from(JSON.stringify(gltf), "utf8");
while (json.length % 4 !== 0) json = Buffer.concat([json, Buffer.from(" ")]);

const total = 12 + 8 + json.length + 8 + binary.length;
const glb = Buffer.alloc(total);
let o = 0;
glb.writeUInt32LE(0x46546c67, o); o += 4;
glb.writeUInt32LE(2, o); o += 4;
glb.writeUInt32LE(total, o); o += 4;
glb.writeUInt32LE(json.length, o); o += 4;
glb.writeUInt32LE(0x4e4f534a, o); o += 4;
json.copy(glb, o); o += json.length;
glb.writeUInt32LE(binary.length, o); o += 4;
glb.writeUInt32LE(0x004e4942, o); o += 4;
binary.copy(glb, o);

fs.mkdirSync(path.dirname(out), { recursive: true });
fs.writeFileSync(out, glb);

const triangles = primitives.reduce((sum, p) => sum + accessors[p.indices].count / 3, 0);
console.log(`tank.glb  ${(glb.length / 1024).toFixed(1)} KB`);
console.log(`  meshes 2 · primitives ${primitives.length} · triangles ${triangles} · materials 3 · tests: parse in engine`);
