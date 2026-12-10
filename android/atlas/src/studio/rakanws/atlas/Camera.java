package studio.rakanws.atlas;

import android.opengl.Matrix;

/**
 * Orbital globe camera. The camera is defined by a geographic focus point, an
 * altitude in Earth radii and a tilt (0 = straight down, 80 = almost horizon).
 * No free-floating 3D camera: a director always knows which place is on screen,
 * which is what makes camera keyframes meaningful later.
 */
final class Camera {

  static final float MIN_ALT = 0.0016f; // ~10 km
  static final float MAX_ALT = 3.2f;

  volatile double lat = 15.37;   // Sana'a by default
  volatile double lon = 44.19;
  volatile float altitude = 0.34f;
  volatile float tilt = 12f;
  float fovY = 44f;

  final float[] view = new float[16];
  final float[] proj = new float[16];
  final float[] viewProj = new float[16];
  final float[] invViewProj = new float[16];
  final float[] eye = new float[3];
  final float[] up = new float[3];
  final float[] east = new float[3];
  final float[] north = new float[3];
  final float[] surface = new float[3];

  private boolean flying;
  private double fromLat, fromLon, toLat, toLon, flyT;
  private float fromAlt, toAlt, fromTilt, toTilt, flyDuration;

  void update(int width, int height) {
    Geodesy.frame(lat, lon, up, east, north);
    double t = Math.max(0, Math.min(82, tilt)) * Geodesy.D2R;
    double c = Math.cos(t), s = Math.sin(t);
    float dx = (float) (up[0] * c - north[0] * s);
    float dy = (float) (up[1] * c - north[1] * s);
    float dz = (float) (up[2] * c - north[2] * s);
    float radius = 1f + Math.max(MIN_ALT * 0.5f, altitude);
    eye[0] = dx * radius;
    eye[1] = dy * radius;
    eye[2] = dz * radius;
    surface[0] = up[0];
    surface[1] = up[1];
    surface[2] = up[2];

    float ux = (float) (up[0] * s + north[0] * c);
    float uy = (float) (up[1] * s + north[1] * c);
    float uz = (float) (up[2] * s + north[2] * c);
    float ul = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
    if (ul < 1e-5f) {
      ux = north[0];
      uy = north[1];
      uz = north[2];
      ul = 1f;
    }
    ux /= ul;
    uy /= ul;
    uz /= ul;

    Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], surface[0], surface[1], surface[2], ux, uy, uz);
    float aspect = height > 0 ? (float) width / (float) height : 1f;
    float near = Math.max(0.00004f, altitude * 0.03f);
    Matrix.perspectiveM(proj, 0, fovY, aspect, near, 9f);
    Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0);
    Matrix.invertM(invViewProj, 0, viewProj, 0);
  }

  void tick(float dt) {
    if (!flying) return;
    flyT += dt;
    float k = (float) Math.min(1.0, flyT / flyDuration);
    float e = k * k * (3f - 2f * k);
    double[] p = Geodesy.slerp(fromLat, fromLon, toLat, toLon, e);
    lat = p[0];
    lon = p[1];
    altitude = fromAlt + (toAlt - fromAlt) * e;
    tilt = fromTilt + (toTilt - fromTilt) * e;
    if (k >= 1f) {
      flying = false;
      lat = toLat;
      lon = toLon;
    }
  }

  void flyTo(double lat, double lon, float alt, float newTilt) {
    fromLat = this.lat;
    fromLon = this.lon;
    fromAlt = this.altitude;
    fromTilt = this.tilt;
    toLat = lat;
    toLon = lon;
    toAlt = Math.max(MIN_ALT, Math.min(MAX_ALT, alt));
    toTilt = newTilt;
    flyT = 0;
    double dist = Geodesy.angleBetween(fromLat, fromLon, toLat, toLon);
    flyDuration = (float) Math.max(0.8, Math.min(2.4, 0.8 + dist * 0.55));
    flying = true;
  }

  void stopFlight() {
    flying = false;
  }

  /** Drag: move the focus point over the sphere. */
  void orbit(float dx, float dy, int width, int height) {
    flying = false;
    double scale = 90.0 / Math.max(320, height) * (0.35 + altitude * 1.8);
    lon -= dx * scale;
    lat += dy * scale;
    lat = Math.max(-84, Math.min(84, lat));
    if (lon > 180) lon -= 360;
    if (lon < -180) lon += 360;
  }

  void zoom(float factor) {
    flying = false;
    altitude = (float) Math.max(MIN_ALT, Math.min(MAX_ALT, altitude / Math.max(0.05f, factor)));
  }

  void addTilt(float degrees) {
    flying = false;
    tilt = Math.max(0f, Math.min(80f, tilt + degrees));
  }

  void setFocus(double lat, double lon) {
    this.lat = Math.max(-84, Math.min(84, lat));
    this.lon = lon;
  }

  /** World-space ray for a screen pixel, used to pick a country under the finger. */
  boolean rayFromScreen(float sx, float sy, int width, int height, float[] origin, float[] dir) {
    if (width <= 0 || height <= 0) return false;
    float ndcX = 2f * sx / width - 1f;
    float ndcY = 1f - 2f * sy / height;
    float[] clip = new float[4];
    float[] a = new float[4];
    float[] b = new float[4];
    Matrix.multiplyMV(a, 0, invViewProj, 0, new float[] { ndcX, ndcY, -1f, 1f }, 0);
    Matrix.multiplyMV(b, 0, invViewProj, 0, new float[] { ndcX, ndcY, 1f, 1f }, 0);
    if (Math.abs(a[3]) < 1e-9f || Math.abs(b[3]) < 1e-9f) return false;
    origin[0] = a[0] / a[3];
    origin[1] = a[1] / a[3];
    origin[2] = a[2] / a[3];
    float x = b[0] / b[3] - origin[0];
    float y = b[1] / b[3] - origin[1];
    float z = b[2] / b[3] - origin[2];
    float len = (float) Math.sqrt(x * x + y * y + z * z);
    if (len < 1e-9f) return false;
    dir[0] = x / len;
    dir[1] = y / len;
    dir[2] = z / len;
    clip = null;
    return true;
  }
}
