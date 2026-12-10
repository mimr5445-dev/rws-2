#!/usr/bin/env node
/**
 * ATLAS asset pipeline · country vector data
 *
 * Input : tools/atlas/data/countries.geojson  (Natural Earth 10m admin-0 via datasets/geo-countries)
 * Output: android/atlas/assets/countries.bin  (compact little-endian binary, see FORMAT below)
 *
 * Nothing here ships GeoJSON parsing to the phone: the device reads a flat binary
 * in one sequential pass, because a 14 MB JSON parse on a mid-range phone is a
 * multi-second stall in the middle of a cinematic studio session.
 *
 * FORMAT  v1  (all integers/floats little-endian)
 *   char[4]  'A','T','C','N'
 *   int32    version = 1
 *   int32    countryCount
 *   int32    ringCount
 *   int32    pointCount
 *   int32    stringBytes
 *   country[countryCount] {
 *     int32 nameOff, int32 isoOff, int32 ringFirst, int32 ringCount,
 *     float minLat, minLon, maxLat, maxLon,   // bbox
 *     float centroidLat, centroidLon          // label / camera target
 *   }
 *   ring[ringCount] {
 *     int32 pointFirst, int32 pointCount, int32 isHole
 *   }
 *   point[pointCount] { float lat, float lon }   // degrees, WGS84
 *   byte[stringBytes]  // UTF-8 names, each NUL-terminated; nameOff/isoOff point at the start
 *
 * Usage: node tools/atlas/build-countries.mjs [--tolerance 0.05] [--min-area 0.01]
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, "../..");
const src = path.join(here, "data/countries.geojson");
const out = path.join(repo, "android/atlas/assets/countries.bin");

const arg = (name, fallback) => {
  const i = process.argv.indexOf(`--${name}`);
  return i > -1 ? Number(process.argv[i + 1]) : fallback;
};
const TOLERANCE = arg("tolerance", 0.05);
const MIN_AREA = arg("min-area", 0.01);

/** Arabic display names for the countries a director reaches for first. */
const AR = {
  Egypt: "مصر", "Saudi Arabia": "السعودية", Yemen: "اليمن", Oman: "عُمان",
  "United Arab Emirates": "الإمارات", Qatar: "قطر", Kuwait: "الكويت", Bahrain: "البحرين",
  Jordan: "الأردن", Lebanon: "لبنان", Syria: "سوريا", Iraq: "العراق", Iran: "إيران",
  Israel: "فلسطين المحتلة", Palestine: "فلسطين", Turkey: "تركيا", Sudan: "السودان",
  Libya: "ليبيا", Tunisia: "تونس", Algeria: "الجزائر", Morocco: "المغرب",
  Mauritania: "موريتانيا", Somalia: "الصومال", Djibouti: "جيبوتي", Ethiopia: "إثيوبيا",
  Eritrea: "إريتريا", "South Sudan": "جنوب السودان", Chad: "تشاد", Niger: "النيجر",
  Mali: "مالي", Senegal: "السنغال", Nigeria: "نيجيريا", Kenya: "كينيا",
  "United States of America": "الولايات المتحدة", Canada: "كندا", Mexico: "المكسيك",
  Brazil: "البرازيل", Argentina: "الأرجنتين", Chile: "تشيلي", Peru: "بيرو",
  Colombia: "كولومبيا", Venezuela: "فنزويلا", "United Kingdom": "المملكة المتحدة",
  France: "فرنسا", Germany: "ألمانيا", Italy: "إيطاليا", Spain: "إسبانيا",
  Portugal: "البرتغال", Netherlands: "هولندا", Belgium: "بلجيكا", Switzerland: "سويسرا",
  Austria: "النمسا", Poland: "بولندا", Ukraine: "أوكرانيا", Russia: "روسيا",
  Belarus: "روسيا البيضاء", Greece: "اليونان", Romania: "رومانيا", Bulgaria: "بلغاريا",
  Hungary: "هنغاريا", Sweden: "السويد", Norway: "النرويج", Finland: "فنلندا",
  Denmark: "الدنمارك", Iceland: "آيسلندا", Ireland: "أيرلندا", China: "الصين",
  India: "الهند", Pakistan: "باكستان", Afghanistan: "أفغانستان", "Central African Republic": "أفريقيا الوسطى",
  Bangladesh: "بنغلاديش", "Sri Lanka": "سريلانكا", Nepal: "نيبال", Myanmar: "ميانمار",
  Thailand: "تايلاند", Vietnam: "فيتنام", Cambodia: "كمبوديا", Laos: "لاوس",
  Malaysia: "ماليزيا", Indonesia: "إندونيسيا", Philippines: "الفلبين", Japan: "اليابان",
  "South Korea": "كوريا الجنوبية", "North Korea": "كوريا الشمالية", Mongolia: "منغوليا",
  Kazakhstan: "كازاخستان", Uzbekistan: "أوزبكستان", Turkmenistan: "تركمانستان",
  Tajikistan: "طاجيكستان", Kyrgyzstan: "قيرغيزستان", Azerbaijan: "أذربيجان",
  Armenia: "أرمينيا", Georgia: "جورجيا", Australia: "أستراليا",
  "New Zealand": "نيوزيلندا", "South Africa": "جنوب أفريقيا", "Democratic Republic of the Congo": "الكونغو الديمقراطية",
  Congo: "الكونغو", Angola: "أنغولا", Mozambique: "موزمبيق", Tanzania: "تنزانيا",
  Uganda: "أوغندا", Ghana: "غانا", "Côte d'Ivoire": "ساحل العاج", Cameroon: "الكاميرون",
  Cuba: "كوبا", Haiti: "هايتي", "Dominican Republic": "الدومينيكان", Bolivia: "بوليفيا",
  Paraguay: "باراغواي", Uruguay: "أوروغواي", Ecuador: "الإكوادور", Greenland: "غرينلاند",
  Antarctica: "القارة القطبية الجنوبية", Taiwan: "تايوان", Serbia: "صربيا",
  Croatia: "كرواتيا", "Czechia": "التشيك", Slovakia: "سلوفاكيا", Slovenia: "سلوفينيا",
  Lithuania: "ليتوانيا", Latvia: "لاتفيا", Estonia: "إستونيا", Albania: "ألبانيا",
  "North Macedonia": "مقدونيا الشمالية", Bosnia: "البوسنة", Montenegro: "الجبل الأسود",
  Moldova: "مولدوفا", Kosovo: "كوسوفو", Cyprus: "قبرص", Malta: "مالطا",
};

if (!fs.existsSync(src)) {
  console.error(
    "missing tools/atlas/data/countries.geojson\n" +
    "  fetch it once (14.6 MB, Natural Earth 10m admin-0 via datasets/geo-countries):\n" +
    "  curl -L https://codeload.github.com/datasets/geo-countries/tar.gz/refs/heads/main -o /tmp/gc.tgz\n" +
    "  tar xzf /tmp/gc.tgz -C /tmp geo-countries-main/data/countries.geojson\n" +
    "  cp /tmp/geo-countries-main/data/countries.geojson tools/atlas/data/\n" +
    "The derived android/atlas/assets/countries.bin is committed, so the app builds without this step."
  );
  process.exit(1);
}

const raw = JSON.parse(fs.readFileSync(src, "utf8"));

/** Perpendicular distance, with longitude compressed by cos(lat) so that
 *  simplification is metric-ish at every latitude instead of over-simplifying
 *  the poles. */
function segDist(p, a, b, k) {
  const px = p[0] * k, py = p[1];
  const ax = a[0] * k, ay = a[1];
  const bx = b[0] * k, by = b[1];
  const dx = bx - ax, dy = by - ay;
  const len2 = dx * dx + dy * dy;
  let t = len2 > 0 ? ((px - ax) * dx + (py - ay) * dy) / len2 : 0;
  t = Math.max(0, Math.min(1, t));
  const qx = ax + dx * t, qy = ay + dy * t;
  return Math.hypot(px - qx, py - qy);
}

function simplify(points, tol) {
  if (points.length < 5) return points;
  const k = Math.cos((points[0][1] * Math.PI) / 180) || 1;
  const keep = new Uint8Array(points.length);
  keep[0] = 1;
  keep[points.length - 1] = 1;
  const stack = [[0, points.length - 1]];
  const tol2 = tol * Math.max(k, 0.15);
  while (stack.length) {
    const [first, last] = stack.pop();
    let best = -1, bestDist = tol2;
    for (let i = first + 1; i < last; i++) {
      const d = segDist(points[i], points[first], points[last], k);
      if (d > bestDist) { bestDist = d; best = i; }
    }
    if (best > -1) {
      keep[best] = 1;
      stack.push([first, best], [best, last]);
    }
  }
  const result = [];
  for (let i = 0; i < points.length; i++) if (keep[i]) result.push(points[i]);
  return result;
}

function ringArea(ring) {
  let a = 0;
  for (let i = 0, n = ring.length - 1; i < n; i++) {
    a += (ring[i + 1][0] - ring[i][0]) * (ring[i + 1][1] + ring[i][1]);
  }
  return Math.abs(a / 2);
}

function centroidOf(ring) {
  let a = 0, cx = 0, cy = 0;
  for (let i = 0, n = ring.length - 1; i < n; i++) {
    const x0 = ring[i][0], y0 = ring[i][1], x1 = ring[i + 1][0], y1 = ring[i + 1][1];
    const cross = x0 * y1 - x1 * y0;
    a += cross;
    cx += (x0 + x1) * cross;
    cy += (y0 + y1) * cross;
  }
  if (Math.abs(a) < 1e-9) {
    let sx = 0, sy = 0;
    for (const p of ring) { sx += p[0]; sy += p[1]; }
    return [sx / ring.length, sy / ring.length];
  }
  a *= 0.5;
  return [cx / (6 * a), cy / (6 * a)];
}

const rings = [];   // { points: [[lon,lat],...], hole }
const countries = []; // { name, iso, nameOff, isoOff, ringFirst, ringCount, bbox, centroid }
const strings = [];
let stringBytes = 0;

const intern = (s) => {
  const off = stringBytes;
  const buf = Buffer.concat([Buffer.from(s, "utf8"), Buffer.from([0])]);
  strings.push(buf);
  stringBytes += buf.length;
  return off;
};

for (const feature of raw.features) {
  const props = feature.properties || {};
  const name = props.name || props.ADMIN || props.NAME || "?";
  const isoRaw = String(props["ISO3166-1-Alpha-2"] || props.ISO_A2 || "");
  // Natural Earth marks disputed / unrecognised areas "-99": keep the shape, drop the code.
  const iso = /^[A-Z]{2}$/.test(isoRaw) ? isoRaw : "";
  const display = AR[name] || name;
  const geom = feature.geometry;
  if (!geom) continue;
  const polygons =
    geom.type === "Polygon" ? [geom.coordinates] : geom.type === "MultiPolygon" ? geom.coordinates : [];
  if (!polygons.length) continue;

  const first = rings.length;
  let minLat = 90, minLon = 180, maxLat = -90, maxLon = -180;
  let bestRing = null, bestArea = -1;
  for (const poly of polygons) {
    poly.forEach((ring, ringIndex) => {
      if (!ring || ring.length < 4) return;
      const cleaned = ring.map((p) => [p[0], p[1]]);
      // close the ring exactly once
      const a = cleaned[0], b = cleaned[cleaned.length - 1];
      if (a[0] !== b[0] || a[1] !== b[1]) cleaned.push([a[0], a[1]]);
      const area = ringArea(cleaned);
      const isHole = ringIndex > 0;
      if (!isHole && area < MIN_AREA) return;
      if (isHole && area < MIN_AREA * 4) return;
      const reduced = simplify(cleaned, TOLERANCE);
      if (reduced.length < 4) return;
      if (!isHole && area > bestArea) { bestArea = area; bestRing = reduced; }
      for (const p of reduced) {
        if (p[1] < minLat) minLat = p[1];
        if (p[1] > maxLat) maxLat = p[1];
        if (p[0] < minLon) minLon = p[0];
        if (p[0] > maxLon) maxLon = p[0];
      }
      rings.push({ points: reduced, hole: isHole ? 1 : 0 });
    });
  }
  if (rings.length === first) continue;
  const c = bestRing ? centroidOf(bestRing) : [0, 0];
  countries.push({
    name, iso, display,
    nameOff: intern(display),
    isoOff: intern(String(iso)),
    ringFirst: first,
    ringCount: rings.length - first,
    bbox: [minLat, minLon, maxLat, maxLon],
    centroid: [c[1], c[0]],
  });
}

// Order is preserved on purpose: country i owns rings [ringFirst, ringFirst+ringCount).
// Picking resolves enclaves by choosing the smallest hit, not by re-ordering this table.

let pointCount = 0;
for (const r of rings) pointCount += r.points.length;

const header = 4 + 4 * 5;
const countryBytes = countries.length * 40;
const ringBytes = rings.length * 12;
const pointBytes = pointCount * 8;
const total = header + countryBytes + ringBytes + pointBytes + stringBytes;
const buf = Buffer.alloc(total);
let o = 0;
buf.write("ATCN", o); o += 4;
buf.writeInt32LE(1, o); o += 4;
buf.writeInt32LE(countries.length, o); o += 4;
buf.writeInt32LE(rings.length, o); o += 4;
buf.writeInt32LE(pointCount, o); o += 4;
buf.writeInt32LE(stringBytes, o); o += 4;

let ringFirst = 0;
for (const c of countries) {
  buf.writeInt32LE(c.nameOff, o); o += 4;
  buf.writeInt32LE(c.isoOff, o); o += 4;
  buf.writeInt32LE(ringFirst, o); o += 4;
  buf.writeInt32LE(c.ringCount, o); o += 4;
  buf.writeFloatLE(c.bbox[0], o); o += 4;
  buf.writeFloatLE(c.bbox[1], o); o += 4;
  buf.writeFloatLE(c.bbox[2], o); o += 4;
  buf.writeFloatLE(c.bbox[3], o); o += 4;
  buf.writeFloatLE(c.centroid[0], o); o += 4;
  buf.writeFloatLE(c.centroid[1], o); o += 4;
  ringFirst += c.ringCount;
}

let pointFirst = 0;
for (const r of rings) {
  buf.writeInt32LE(pointFirst, o); o += 4;
  buf.writeInt32LE(r.points.length, o); o += 4;
  buf.writeInt32LE(r.hole, o); o += 4;
  pointFirst += r.points.length;
}

for (const r of rings) {
  for (const p of r.points) {
    buf.writeFloatLE(p[1], o); o += 4; // lat
    buf.writeFloatLE(p[0], o); o += 4; // lon
  }
}

for (const s of strings) { s.copy(buf, o); o += s.length; }
if (o !== total) throw new Error(`size mismatch ${o} != ${total}`);

fs.mkdirSync(path.dirname(out), { recursive: true });
fs.writeFileSync(out, buf);

const byRing = [...countries].sort((a, b) => b.ringCount - a.ringCount).slice(0, 5);
console.log(`countries.bin  ${(total / 1024).toFixed(1)} KB`);
console.log(`  countries ${countries.length} · rings ${rings.length} · points ${pointCount} · strings ${stringBytes} B`);
console.log(`  tolerance ${TOLERANCE}° · min area ${MIN_AREA}°²`);
console.log(`  heaviest: ${byRing.map((c) => `${c.display}(${c.ringCount})`).join(", ")}`);
