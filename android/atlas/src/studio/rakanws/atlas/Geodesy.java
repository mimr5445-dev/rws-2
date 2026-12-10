package studio.rakanws.atlas;

/**
 * Geodesy on a perfect sphere (WGS84 sphere approximation, 6371 km).
 *
 * The whole engine works in one world space: a unit sphere (radius 1) with +Y at
 * the north pole, +X at longitude 0 and +Z at longitude +90°. One world unit is
 * therefore 6371 km. Every metric quantity (unit sizes, altitudes, distances) is
 * converted through R_METRES so the renderer never has to guess a scale.
 */
final class Geodesy {

  static final double R_METRES = 6371000.0;
  static final double D2R = Math.PI / 180.0;
  static final double R2D = 180.0 / Math.PI;

  private Geodesy() {}

  /** Latitude/longitude (degrees) to a point on the unit sphere. */
  static void latLonToUnit(double lat, double lon, float[] out) {
    double la = lat * D2R;
    double lo = lon * D2R;
    double cl = Math.cos(la);
    out[0] = (float) (cl * Math.cos(lo));
    out[1] = (float) Math.sin(la);
    out[2] = (float) (cl * Math.sin(lo));
  }

  static float[] latLonToUnit(double lat, double lon) {
    float[] out = new float[3];
    latLonToUnit(lat, lon, out);
    return out;
  }

  /** Point on the unit sphere to latitude/longitude (degrees). */
  static double[] unitToLatLon(float x, float y, float z) {
    double len = Math.sqrt((double) x * x + (double) y * y + (double) z * z);
    if (len < 1e-9) return new double[] { 0, 0 };
    double ny = Math.max(-1, Math.min(1, y / len));
    double lat = Math.asin(ny) * R2D;
    double lon = Math.atan2(z, x) * R2D;
    return new double[] { lat, lon };
  }

  /** Local east / north / up basis (ENU) at a geographic position. */
  static void frame(double lat, double lon, float[] up, float[] east, float[] north) {
    latLonToUnit(lat, lon, up);
    double la = lat * D2R;
    double lo = lon * D2R;
    double sl = Math.sin(la), cl = Math.cos(la);
    double so = Math.sin(lo), co = Math.cos(lo);
    if (east != null) {
      east[0] = (float) (-so);
      east[1] = 0f;
      east[2] = (float) (co);
    }
    if (north != null) {
      north[0] = (float) (-sl * co);
      north[1] = (float) (cl);
      north[2] = (float) (-sl * so);
    }
  }

  /** Central angle in radians between two geographic points. */
  static double angleBetween(double lat1, double lon1, double lat2, double lon2) {
    double p1 = lat1 * D2R, p2 = lat2 * D2R;
    double dp = p2 - p1, dl = (lon2 - lon1) * D2R;
    double a =
      Math.sin(dp / 2) * Math.sin(dp / 2) +
      Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
    return 2 * Math.asin(Math.min(1, Math.sqrt(Math.max(0, a))));
  }

  static double distanceMetres(double lat1, double lon1, double lat2, double lon2) {
    return angleBetween(lat1, lon1, lat2, lon2) * R_METRES;
  }

  /**
   * Great-circle interpolation between two geographic points, t in [0,1].
   * Returns { lat, lon } in degrees. This is what makes a unit travel the way a
   * real vehicle would on the sphere instead of cutting a chord through the planet.
   */
  static double[] slerp(double lat1, double lon1, double lat2, double lon2, double t) {
    float[] a = latLonToUnit(lat1, lon1);
    float[] b = latLonToUnit(lat2, lon2);
    double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    dot = Math.max(-1, Math.min(1, dot));
    double omega = Math.acos(dot);
    if (omega < 1e-6) {
      return new double[] { lat1 + (lat2 - lat1) * t, lon1 + (lon2 - lon1) * t };
    }
    double s = Math.sin(omega);
    double wa = Math.sin((1 - t) * omega) / s;
    double wb = Math.sin(t * omega) / s;
    float x = (float) (a[0] * wa + b[0] * wb);
    float y = (float) (a[1] * wa + b[1] * wb);
    float z = (float) (a[2] * wa + b[2] * wb);
    return unitToLatLon(x, y, z);
  }

  /** Initial bearing in degrees (0 = north, clockwise) from point 1 to point 2. */
  static double bearing(double lat1, double lon1, double lat2, double lon2) {
    float[] up = new float[3], east = new float[3], north = new float[3];
    frame(lat1, lon1, up, east, north);
    float[] a = latLonToUnit(lat1, lon1);
    float[] b = latLonToUnit(lat2, lon2);
    float dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2];
    double e = dx * east[0] + dy * east[1] + dz * east[2];
    double n = dx * north[0] + dy * north[1] + dz * north[2];
    return Math.atan2(e, n) * R2D;
  }

  /**
   * Ray / unit-sphere intersection. Returns the smallest positive distance or -1.
   * Used for "tap the globe" picking with real geographic accuracy.
   */
  static double raySphere(float[] origin, float[] dir) {
    double ox = origin[0], oy = origin[1], oz = origin[2];
    double dx = dir[0], dy = dir[1], dz = dir[2];
    double b = ox * dx + oy * dy + oz * dz;
    double c = ox * ox + oy * oy + oz * oz - 1.0;
    double disc = b * b - c;
    if (disc < 0) return -1;
    double sq = Math.sqrt(disc);
    double t0 = -b - sq;
    double t1 = -b + sq;
    if (t0 > 1e-6) return t0;
    if (t1 > 1e-6) return t1;
    return -1;
  }
}
