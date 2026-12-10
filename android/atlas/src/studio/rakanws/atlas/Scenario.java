package studio.rakanws.atlas;

import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The replayable scenario core.
 *
 * A scenario is pure data plus a pure function of time: position(t), heading(t).
 * Nothing about the timeline lives inside the renderer, because the same function
 * will drive the preview, the offscreen frame exporter and the MP4 encoder. That
 * is the whole reason scrubbing is exact and export can be deterministic.
 */
final class Scenario {

  private static final String TAG = "ATLAS";
  static final int VERSION = 1;

  static final class Waypoint {
    final double lat;
    final double lon;
    final String label;

    Waypoint(double lat, double lon, String label) {
      this.lat = lat;
      this.lon = lon;
      this.label = label == null ? "" : label;
    }
  }

  final List<Waypoint> route = new ArrayList<Waypoint>();
  private double[] cumulative = new double[] { 0 };

  /** Immutable view for the UI thread: the GL thread owns the live route list. */
  volatile Waypoint[] snapshot = new Waypoint[0];

  volatile double duration = 26.0;
  volatile double time = 0;
  volatile boolean playing = false;
  volatile float speed = 1f;
  boolean loop = true;
  volatile float turretYaw = 0f;
  boolean turretSweep = false;

  Scenario() {
    route.add(new Waypoint(15.3694, 44.1910, "صنعاء"));
    route.add(new Waypoint(14.5420, 44.2950, "رداع"));
    route.add(new Waypoint(13.5795, 44.0209, "تعز"));
    route.add(new Waypoint(12.7855, 45.0187, "عدن"));
    rebuild();
  }

  void rebuild() {
    int n = route.size();
    double[] cum = new double[Math.max(1, n)];
    double total = 0;
    cum[0] = 0;
    for (int i = 1; i < n; i++) {
      Waypoint a = route.get(i - 1);
      Waypoint b = route.get(i);
      total += Geodesy.angleBetween(a.lat, a.lon, b.lat, b.lon);
      cum[i] = total;
    }
    cumulative = cum;
    snapshot = route.toArray(new Waypoint[0]);
  }

  void addWaypoint(double lat, double lon, String label) {
    route.add(new Waypoint(lat, lon, label));
    rebuild();
    duration = Math.max(8, duration + 6);
  }

  void removeWaypoint(int index) {
    if (index < 0 || index >= route.size() || route.size() <= 2) return;
    route.remove(index);
    rebuild();
  }

  void clearRoute() {
    route.clear();
    rebuild();
  }

  double routeLengthMetres() {
    if (route.size() < 2) return 0;
    return cumulative[route.size() - 1] * Geodesy.R_METRES;
  }

  private double totalAngle() {
    return route.size() < 2 ? 0 : cumulative[route.size() - 1];
  }

  /** Position of the unit at time t, interpolated along the great circle. */
  double[] positionAt(double t) {
    if (route.isEmpty()) return new double[] { 0, 0 };
    if (route.size() == 1) return new double[] { route.get(0).lat, route.get(0).lon };
    double u = duration <= 0.001 ? 0 : Math.max(0, Math.min(1, t / duration));
    double d = u * totalAngle();
    int n = route.size();
    int seg = 1;
    while (seg < n - 1 && cumulative[seg] < d) seg++;
    double span = cumulative[seg] - cumulative[seg - 1];
    double local = span <= 1e-12 ? 0 : (d - cumulative[seg - 1]) / span;
    Waypoint a = route.get(seg - 1);
    Waypoint b = route.get(seg);
    return Geodesy.slerp(a.lat, a.lon, b.lat, b.lon, local);
  }

  /** True compass heading of the unit at time t (degrees clockwise from north). */
  double headingAt(double t) {
    if (route.size() < 2) return 0;
    double step = Math.max(0.05, duration * 0.004);
    double[] p0 = positionAt(Math.max(0, t));
    double[] p1 = positionAt(Math.min(duration, Math.max(0, t) + step));
    if (Geodesy.angleBetween(p0[0], p0[1], p1[0], p1[1]) < 1e-7) {
      if (t <= 0) {
        double[] a = positionAt(0);
        double[] b = positionAt(step);
        return Geodesy.bearing(a[0], a[1], b[0], b[1]);
      }
      double[] a = positionAt(duration - step);
      double[] b = positionAt(duration);
      return Geodesy.bearing(a[0], a[1], b[0], b[1]);
    }
    return Geodesy.bearing(p0[0], p0[1], p1[0], p1[1]);
  }

  void update(float dt) {
    if (playing) {
      time += dt * speed;
      if (time >= duration) {
        if (loop) time = 0;
        else {
          time = duration;
          playing = false;
        }
      }
    }
    if (turretSweep) {
      turretYaw += dt * 18f;
      if (turretYaw > 360f) turretYaw -= 360f;
    }
  }

  void seek(double t) {
    time = Math.max(0, Math.min(duration, t));
  }

  JSONObject toJson() throws Exception {
    JSONObject o = new JSONObject();
    o.put("format", "atlas.scenario");
    o.put("version", VERSION);
    JSONArray wps = new JSONArray();
    for (int i = 0; i < route.size(); i++) {
      Waypoint w = route.get(i);
      JSONObject wj = new JSONObject();
      wj.put("lat", w.lat);
      wj.put("lon", w.lon);
      wj.put("label", w.label);
      wps.put(wj);
    }
    o.put("route", wps);
    o.put("duration", duration);
    o.put("time", time);
    o.put("speed", speed);
    o.put("loop", loop);
    o.put("turretYaw", turretYaw);
    o.put("turretSweep", turretSweep);
    return o;
  }

  void fromJson(JSONObject o) throws Exception {
    if (!o.has("route")) return;
    JSONArray wps = o.getJSONArray("route");
    route.clear();
    for (int i = 0; i < wps.length(); i++) {
      JSONObject wj = wps.getJSONObject(i);
      route.add(new Waypoint(wj.getDouble("lat"), wj.getDouble("lon"), wj.optString("label", "")));
    }
    duration = o.optDouble("duration", duration);
    time = o.optDouble("time", 0);
    speed = safetySpeed((float) o.optDouble("speed", 1));
    loop = o.optBoolean("loop", true);
    turretYaw = (float) o.optDouble("turretYaw", 0);
    turretSweep = o.optBoolean("turretSweep", false);
    rebuild();
  }

  private static float safetySpeed(float s) {
    if (s < 0.1f) return 0.1f;
    if (s > 4f) return 4f;
    return s;
  }

  void save(File file) {
    try {
      FileOutputStream out = new FileOutputStream(file);
      try {
        out.write(toJson().toString(2).getBytes("UTF-8"));
      } finally {
        out.close();
      }
    } catch (Exception e) {
      Log.w(TAG, "scenario save failed: " + e.getMessage());
    }
  }

  boolean load(File file) {
    if (!file.exists()) return false;
    try {
      FileInputStream in = new FileInputStream(file);
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
      } finally {
        in.close();
      }
      fromJson(new JSONObject(new String(bytes.toByteArray(), "UTF-8")));
      return true;
    } catch (Exception e) {
      Log.w(TAG, "scenario load failed: " + e.getMessage());
      return false;
    }
  }
}
