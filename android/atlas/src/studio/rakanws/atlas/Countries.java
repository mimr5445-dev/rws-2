package studio.rakanws.atlas;

import android.content.res.AssetManager;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Country vector data (Natural Earth admin-0, simplified offline by
 * tools/atlas/build-countries.mjs into android/atlas/assets/countries.bin).
 *
 * Kept entirely out of the renderer: this class answers two questions —
 * "which country owns this latitude/longitude" and "give me the border polylines".
 * The globe shader only ever sees triangles and lines.
 */
final class Countries {

  private static final String TAG = "ATLAS";
  private static final String ASSET = "countries.bin";

  int count;
  int ringCount;
  int pointCount;

  String[] name;
  String[] iso;
  int[] ringFirst;
  int[] ringLength;
  float[] bbox;      // 4 floats per country: minLat, minLon, maxLat, maxLon
  float[] centroid;  // 2 floats per country

  int[] rPointFirst;
  int[] rPointCount;
  int[] rHole;
  float[] rBbox;     // 4 floats per ring, computed at load time for fast picking
  float[] points;    // 2 floats per point: lat, lon

  /** Border polylines in world space (unit sphere, lifted), 3 floats per vertex. */
  float[] borderVertices;
  int[] borderIndices;
  int borderVertexCount;

  static Countries load(AssetManager assets) throws IOException {
    byte[] raw = readAll(assets.open(ASSET));
    ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    byte[] magic = new byte[4];
    b.get(magic);
    if (magic[0] != 'A' || magic[1] != 'T' || magic[2] != 'C' || magic[3] != 'N') {
      throw new IOException("countries.bin: bad magic");
    }
    int version = b.getInt();
    if (version != 1) throw new IOException("countries.bin: unsupported version " + version);

    Countries c = new Countries();
    c.count = b.getInt();
    c.ringCount = b.getInt();
    c.pointCount = b.getInt();
    int stringBytes = b.getInt();

    c.name = new String[c.count];
    c.iso = new String[c.count];
    c.ringFirst = new int[c.count];
    c.ringLength = new int[c.count];
    c.bbox = new float[c.count * 4];
    c.centroid = new float[c.count * 2];

    int[] nameOff = new int[c.count];
    int[] isoOff = new int[c.count];
    for (int i = 0; i < c.count; i++) {
      nameOff[i] = b.getInt();
      isoOff[i] = b.getInt();
      c.ringFirst[i] = b.getInt();
      c.ringLength[i] = b.getInt();
      for (int k = 0; k < 4; k++) c.bbox[i * 4 + k] = b.getFloat();
      for (int k = 0; k < 2; k++) c.centroid[i * 2 + k] = b.getFloat();
    }

    c.rPointFirst = new int[c.ringCount];
    c.rPointCount = new int[c.ringCount];
    c.rHole = new int[c.ringCount];
    for (int r = 0; r < c.ringCount; r++) {
      c.rPointFirst[r] = b.getInt();
      c.rPointCount[r] = b.getInt();
      c.rHole[r] = b.getInt();
    }

    c.points = new float[c.pointCount * 2];
    for (int p = 0; p < c.pointCount * 2; p++) c.points[p] = b.getFloat();

    int stringStart = b.position();
    byte[] names = new byte[stringBytes];
    System.arraycopy(raw, stringStart, names, 0, stringBytes);
    for (int i = 0; i < c.count; i++) {
      c.name[i] = readString(names, nameOff[i]);
      c.iso[i] = readString(names, isoOff[i]);
    }

    c.buildRingBoxes();
    c.buildBorders();
    Log.i(TAG, "countries: " + c.count + " · rings " + c.ringCount + " · points " + c.pointCount);
    return c;
  }

  private static String readString(byte[] blob, int offset) {
    int end = offset;
    while (end < blob.length && blob[end] != 0) end++;
    try {
      return new String(blob, offset, end - offset, "UTF-8");
    } catch (Exception e) {
      return "";
    }
  }

  private static byte[] readAll(InputStream in) throws IOException {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream(600000);
      byte[] buf = new byte[16384];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      return out.toByteArray();
    } finally {
      in.close();
    }
  }

  private void buildRingBoxes() {
    rBbox = new float[ringCount * 4];
    for (int r = 0; r < ringCount; r++) {
      int first = rPointFirst[r];
      int n = rPointCount[r];
      float minLat = 90, minLon = 180, maxLat = -90, maxLon = -180;
      for (int i = 0; i < n; i++) {
        float lat = points[(first + i) * 2];
        float lon = points[(first + i) * 2 + 1];
        if (lat < minLat) minLat = lat;
        if (lat > maxLat) maxLat = lat;
        if (lon < minLon) minLon = lon;
        if (lon > maxLon) maxLon = lon;
      }
      rBbox[r * 4] = minLat;
      rBbox[r * 4 + 1] = minLon;
      rBbox[r * 4 + 2] = maxLat;
      rBbox[r * 4 + 3] = maxLon;
    }
  }

  /** One lifted polyline set for every border on Earth, drawn as GL_LINES. */
  private void buildBorders() {
    borderVertexCount = pointCount;
    borderVertices = new float[pointCount * 3];
    float[] v = new float[3];
    float lift = 1.0012f;
    for (int i = 0; i < pointCount; i++) {
      Geodesy.latLonToUnit(points[i * 2], points[i * 2 + 1], v);
      borderVertices[i * 3] = v[0] * lift;
      borderVertices[i * 3 + 1] = v[1] * lift;
      borderVertices[i * 3 + 2] = v[2] * lift;
    }
    int segments = 0;
    for (int r = 0; r < ringCount; r++) segments += rPointCount[r] - 1;
    borderIndices = new int[segments * 2];
    int o = 0;
    for (int r = 0; r < ringCount; r++) {
      int first = rPointFirst[r];
      int n = rPointCount[r];
      for (int i = 0; i < n - 1; i++) {
        borderIndices[o++] = first + i;
        borderIndices[o++] = first + i + 1;
      }
    }
  }

  /** Vertices of one country's outline, lifted a little further than the borders. */
  float[] outlineFor(int country, int[] outRingStarts, int[] outRingLengths) {
    if (country < 0 || country >= count) return null;
    int first = ringFirst[country];
    int rings = ringLength[country];
    int totalPoints = 0;
    for (int r = 0; r < rings; r++) totalPoints += rPointCount[first + r];
    float[] out = new float[totalPoints * 3];
    int v = 0;
    int p = 0;
    for (int r = 0; r < rings; r++) {
      outRingStarts[r] = p;
      outRingLengths[r] = rPointCount[first + r];
      for (int i = 0; i < rPointCount[first + r]; i++) {
        int idx = rPointFirst[first + r] + i;
        float[] u = Geodesy.latLonToUnit(points[idx * 2], points[idx * 2 + 1]);
        out[v++] = u[0] * 1.0022f;
        out[v++] = u[1] * 1.0022f;
        out[v++] = u[2] * 1.0022f;
        p++;
      }
    }
    return out;
  }

  /**
   * Which country contains this point? Rings are tested from the most specific
   * match (smallest bounding box) so enclaves and islands win over their parent.
   * Returns -1 for open ocean.
   */
  int pick(double lat, double lon) {
    int best = -1;
    double bestArea = Double.MAX_VALUE;
    for (int i = 0; i < count; i++) {
      float minLat = bbox[i * 4], minLon = bbox[i * 4 + 1];
      float maxLat = bbox[i * 4 + 2], maxLon = bbox[i * 4 + 3];
      if (lat < minLat || lat > maxLat || lon < minLon || lon > maxLon) continue;
      boolean inside = false;
      for (int r = ringFirst[i]; r < ringFirst[i] + ringLength[i]; r++) {
        if (lat < rBbox[r * 4] || lat > rBbox[r * 4 + 2]) continue;
        if (lon < rBbox[r * 4 + 1] || lon > rBbox[r * 4 + 3]) continue;
        if (!ringContains(r, lat, lon)) continue;
        if (rHole[r] == 1) {
          inside = false;
          break;
        }
        inside = true;
      }
      if (!inside) continue;
      double w = (double) (maxLat - minLat) * (maxLon - minLon);
      if (w < bestArea) {
        bestArea = w;
        best = i;
      }
    }
    return best;
  }

  private boolean ringContains(int ring, double lat, double lon) {
    int first = rPointFirst[ring];
    int n = rPointCount[ring];
    boolean inside = false;
    for (int i = 0, j = n - 1; i < n; j = i++) {
      double yi = points[(first + i) * 2], xi = points[(first + i) * 2 + 1];
      double yj = points[(first + j) * 2], xj = points[(first + j) * 2 + 1];
      if (((yi > lat) != (yj > lat)) && (lon < (xj - xi) * (lat - yi) / (yj - yi + 1e-12) + xi)) {
        inside = !inside;
      }
    }
    return inside;
  }

  String label(int country) {
    if (country < 0 || country >= count) return "المحيط المفتوح";
    return name[country];
  }

  /** Nearest country centroid — used when the camera needs a safe target. */
  int nearestTo(double lat, double lon) {
    int best = -1;
    double bestAngle = Double.MAX_VALUE;
    for (int i = 0; i < count; i++) {
      double a = Geodesy.angleBetween(lat, lon, centroid[i * 2], centroid[i * 2 + 1]);
      if (a < bestAngle) {
        bestAngle = a;
        best = i;
      }
    }
    return best;
  }
}
