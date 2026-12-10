package studio.rakanws.atlas;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.util.Log;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Frame orchestrator.
 *
 * One frame is: advance the scenario clock, place the unit, fit the shadow map,
 * draw sky + globe + borders + selection + unit into the offscreen target, then
 * bloom + filmic composite to the screen. Every pixel of the 3D scene is produced
 * by OpenGL ES 3.0 shaders in this process.
 */
final class AtlasRenderer implements GLSurfaceView.Renderer {

  private static final String TAG = "ATLAS";

  interface Listener {
    void onState(State state);
    void onScreenshot(Bitmap bitmap);
  }

  static final class State {
    float fps;
    double time;
    double duration;
    boolean playing;
    float speed;
    float altitude;
    float tilt;
    double lat;
    double lon;
    String country = "";
    int waypoints;
    float turretYaw;
    boolean loop;
    String glVersion = "";
    String glRenderer = "";
    int triangles;
    boolean hdr;
    String error;
    String message = "";
  }

  private final Context context;
  private final Listener listener;
  final Camera camera = new Camera();
  final Look look = new Look();
  final Scenario scenario = new Scenario();
  final File projectFile;

  private Globe globe;
  private Sky sky;
  private Shadow shadow;
  private Post post;
  private UnitLayer units;

  private int width = 1, height = 1;
  private long lastFrameNanos;
  private long fpsStartNanos;
  private int fpsFrames;
  private float fps;
  private long stateTimeNanos;
  private String error;

  private double unitLat;
  private double unitLon;
  private double unitHeading;
  private long frameIndex;

  private volatile float pickX, pickY;
  private volatile boolean pickPending;
  private volatile boolean shotPending;
  private volatile int selectRequest = Integer.MIN_VALUE;
  private volatile String message = "جاهز";

  private String glVersion = "";
  private String glRenderer = "";

  AtlasRenderer(Context context, Listener listener) {
    this.context = context.getApplicationContext();
    this.listener = listener;
    this.projectFile = new File(this.context.getFilesDir(), "atlas-project.json");
    look.refresh();
    scenario.load(projectFile);
    double[] start = scenario.positionAt(scenario.time);
    camera.lat = start[0];
    camera.lon = start[1];
    camera.altitude = 0.22f;
    camera.tilt = 9f;
  }

  @Override
  public void onSurfaceCreated(GL10 unused, EGLConfig config) {
    lastFrameNanos = System.nanoTime();
    fpsStartNanos = lastFrameNanos;
    glVersion = GLES30.glGetString(GLES30.GL_VERSION);
    glRenderer = GLES30.glGetString(GLES30.GL_RENDERER);
    Log.i(TAG, "GL_VERSION " + glVersion + " · GL_RENDERER " + glRenderer);
    try {
      sky = new Sky();
      shadow = new Shadow();
      post = new Post();
      units = new UnitLayer(context, "tank.glb");
      globe = new Globe(context);
      error = null;
      message = "المحرك جاهز";
    } catch (Throwable t) {
      error = t.getClass().getSimpleName() + ": " + t.getMessage();
      Log.e(TAG, "init failed", t);
    }
  }

  @Override
  public void onSurfaceChanged(GL10 unused, int w, int h) {
    width = Math.max(1, w);
    height = Math.max(1, h);
    if (post != null) post.resize(width, height);
    camera.update(width, height);
    Log.i(TAG, "surface " + width + "x" + height + " density " + context.getResources().getDisplayMetrics().densityDpi);
  }

  @Override
  public void onDrawFrame(GL10 unused) {
    if (error != null) {
      GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
      GLES30.glViewport(0, 0, width, height);
      GLES30.glClearColor(0.10f, 0.02f, 0.03f, 1f);
      GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
      publishState();
      return;
    }
    long now = System.nanoTime();
    float dt = Math.min(0.08f, (now - lastFrameNanos) / 1e9f);
    lastFrameNanos = now;
    frameIndex++;

    try {
      handleRequests();
      step(dt);
      render();
      captureIfNeeded();
      fpsFrames++;
      if (now - fpsStartNanos > 500_000_000L) {
        fps = fpsFrames * 1e9f / (now - fpsStartNanos);
        fpsFrames = 0;
        fpsStartNanos = now;
      }
      publishState();
    } catch (Throwable t) {
      error = t.getClass().getSimpleName() + ": " + t.getMessage();
      Log.e(TAG, "frame failed", t);
    }
  }

  private void handleRequests() {
    if (pickPending) {
      pickPending = false;
      int picked = pickCountry(pickX, pickY);
      selectRequest = picked;
      if (picked >= 0) {
        scenario.seek(scenario.time);
        message = "دولة محددة: " + globe.countries.label(picked);
      } else {
        message = "المحيط المفتوح";
      }
    }
    if (selectRequest != Integer.MIN_VALUE) {
      int s = selectRequest;
      selectRequest = Integer.MIN_VALUE;
      if (globe != null) globe.select(s);
    }
  }

  private int pickCountry(float sx, float sy) {
    float[] origin = new float[3];
    float[] dir = new float[3];
    if (!camera.rayFromScreen(sx, sy, width, height, origin, dir)) return -1;
    double t = Geodesy.raySphere(origin, dir);
    if (t < 0) return -1;
    float hx = origin[0] + dir[0] * (float) t;
    float hy = origin[1] + dir[1] * (float) t;
    float hz = origin[2] + dir[2] * (float) t;
    double[] ll = Geodesy.unitToLatLon(hx, hy, hz);
    return globe.countries.pick(ll[0], ll[1]);
  }

  private void step(float dt) {
    look.refresh();
    scenario.update(dt);
    double t = scenario.time;
    double[] p = scenario.positionAt(t);
    unitLat = p[0];
    unitLon = p[1];
    unitHeading = scenario.headingAt(t);
    if (look.autoOrbit) {
      camera.orbit(dt * 150f, 0f, width, height);
    }
    if (look.followUnit) {
      camera.setFocus(unitLat, unitLon);
    }
    if (look.cinematicDrift) {
      camera.tilt = (float) (11.0 + 6.0 * Math.sin(t * 0.33));
      camera.altitude = (float) (0.215 + 0.035 * Math.sin(t * 0.21));
    }
    camera.tick(dt);
    camera.update(width, height);
    units.place(unitLat, unitLon, unitHeading, look.symbolScale);
    units.turretYaw = scenario.turretYaw;
    units.fitShadow(shadow);
  }

  private void render() {
    if (post == null || globe == null) return;
    shadow.begin();
    units.drawDepth(shadow);
    shadow.end(width, height);

    post.beginScene();
    sky.draw(camera, look);
    globe.drawEarth(camera, look, shadow);
    globe.drawBorders(camera, look);
    globe.drawSelection(camera);
    units.draw(camera, look);
    post.endScene();
    float exposure = look.post ? look.exposure : 1.0f;
    post.composite(exposure,
      look.post ? look.bloom : 0f,
      look.post ? look.vignette : 0f,
      (float) (frameIndex / 60.0));
  }

  private void captureIfNeeded() {
    if (!shotPending) return;
    shotPending = false;
    try {
      int w = width, h = height;
      ByteBuffer buffer = ByteBuffer.allocateDirect(w * h * 4);
      GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer);
      buffer.position(0);
      Bitmap raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      raw.copyPixelsFromBuffer(buffer);
      Matrix flip = new Matrix();
      flip.postScale(1f, -1f);
      Bitmap flipped = Bitmap.createBitmap(raw, 0, 0, w, h, flip, false);
      raw.recycle();
      listener.onScreenshot(flipped);
      message = "حُفظت اللقطة";
    } catch (Throwable t) {
      message = "تعذّرت اللقطة: " + t.getMessage();
    }
  }

  private void publishState() {
    long now = System.nanoTime();
    if (now - stateTimeNanos < 250_000_000L) return;
    stateTimeNanos = now;
    State s = new State();
    s.fps = fps;
    s.time = scenario.time;
    s.duration = scenario.duration;
    s.playing = scenario.playing;
    s.speed = scenario.speed;
    s.altitude = camera.altitude;
    s.tilt = camera.tilt;
    s.lat = unitLat;
    s.lon = unitLon;
    s.country = globe != null && globe.selected >= 0 ? globe.countries.label(globe.selected) : "";
    s.waypoints = scenario.route.size();
    s.turretYaw = scenario.turretYaw;
    s.loop = scenario.loop;
    s.glVersion = glVersion;
    s.glRenderer = glRenderer;
    s.triangles = units != null ? units.triangles() : 0;
    s.hdr = post != null && post.hdr();
    s.error = error;
    s.message = message;
    listener.onState(s);
  }

  void saveProject() {
    scenario.save(projectFile);
  }

  void requestPick(float x, float y) {
    pickX = x;
    pickY = y;
    pickPending = true;
  }

  void requestScreenshot() {
    shotPending = true;
  }

  void select(int country) {
    selectRequest = country;
  }

  void note(String text) {
    message = text;
  }

  boolean hasSelection() {
    return selectRequest != Integer.MIN_VALUE || (globe != null && globe.selected >= 0);
  }

  int selectedCountry() {
    return globe != null ? globe.selected : -1;
  }

  /** Fly the camera to the centroid of the country currently selected. */
  void flyToSelected() {
    if (globe == null || globe.selected < 0) {
      note("اختر دولة على الكرة أولًا");
      return;
    }
    int c = globe.selected;
    camera.flyTo(globe.countries.centroid[c * 2], globe.countries.centroid[c * 2 + 1], 0.16f, 22f);
    note("الطيران إلى " + globe.countries.label(c));
  }

  void flyToUnit() {
    camera.flyTo(unitLat, unitLon, 0.02f, 34f);
    note("الكاميرا تتبع الوحدة");
  }

  void addSelectedAsWaypoint() {
    if (globe == null || globe.selected < 0) {
      note("اختر دولة أولًا");
      return;
    }
    int c = globe.selected;
    scenario.addWaypoint(globe.countries.centroid[c * 2], globe.countries.centroid[c * 2 + 1], globe.countries.label(c));
    note("أُضيفت " + globe.countries.label(c) + " إلى المسار");
  }

  void addUnitPositionAsWaypoint() {
    scenario.addWaypoint(unitLat, unitLon, "نقطة");
    note("أُضيف موضع الوحدة إلى المسار");
  }

  String unitLabel() {
    return String.format(java.util.Locale.US, "%.2f°, %.2f°", unitLat, unitLon);
  }

  int waypointCount() {
    return scenario.route.size();
  }

  String countryName(int index) {
    return globe != null ? globe.countries.label(index) : "";
  }
}
