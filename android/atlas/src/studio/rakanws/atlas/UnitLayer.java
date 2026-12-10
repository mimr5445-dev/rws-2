package studio.rakanws.atlas;

import android.content.Context;
import android.opengl.GLES30;
import android.opengl.Matrix;
import java.nio.IntBuffer;

/**
 * Real 3D units placed at real coordinates.
 *
 * A unit is a glTF node tree drawn with its own PBR-ish shader, oriented by the
 * local ENU (east/north/up) frame at its latitude/longitude, scaled by a
 * deliberate symbolic factor because a 7 m tank is sub-pixel from orbit. The same
 * transform feeds the shadow map, so the shadow on the globe is physically
 * aligned with the model.
 */
final class UnitLayer {

  private final Gltf model;
  private final int program;
  private final int depthProgram;

  private final int uMvp, uModel, uBaseColor, uMetallic, uRoughness, uSunDir, uSunColor, uCamPos, uFn;
  private final int uDepthMvp;

  private int markerProgram, markerVbo, markerVertices = 65;
  private int uMarkerMvp, uMarkerColor;
  private final float[] markerLocal = new float[16];
  private final float[] markerMvp = new float[16];
  boolean showMarker = true;

  final float[] world = new float[16];
  final float[] up = new float[3];
  final float[] east = new float[3];
  final float[] north = new float[3];
  final float[] forward = new float[3];
  final float[] position = new float[3];

  private final float[] tmp = new float[16];
  private final float[] nodeM = new float[16];
  private final float[] mvp = new float[16];
  private final float[] viewProj = new float[16];

  float turretYaw = 0f;
  float boundingRadiusMetres = 4.4f;
  double lat = 15.37, lon = 44.19, heading = 0;
  float symbolScale = 9000f;
  float distanceToCamera = 1f;

  private static final String UNIT_VERT =
    "#version 300 es\n" +
    "layout(location = 0) in vec3 aPos;\n" +
    "layout(location = 1) in vec3 aNormal;\n" +
    "uniform mat4 uMvp;\n" +
    "uniform mat4 uModel;\n" +
    "out vec3 vNormal;\n" +
    "out vec3 vWorld;\n" +
    "void main() {\n" +
    "  vWorld = (uModel * vec4(aPos, 1.0)).xyz;\n" +
    "  vNormal = normalize(mat3(uModel) * aNormal);\n" +
    "  gl_Position = uMvp * vec4(aPos, 1.0);\n" +
    "}\n";

  private static final String UNIT_FRAG =
    "#version 300 es\n" +
    "precision highp float;\n" +
    "in vec3 vNormal;\n" +
    "in vec3 vWorld;\n" +
    "uniform vec3 uBaseColor;\n" +
    "uniform float uMetallic;\n" +
    "uniform float uRoughness;\n" +
    "uniform vec3 uSunDir;\n" +
    "uniform vec3 uSunColor;\n" +
    "uniform vec3 uCamPos;\n" +
    "uniform float uFn;\n" +
    "out vec4 outColor;\n" +
    "void main() {\n" +
    "  vec3 N = normalize(vNormal);\n" +
    "  vec3 L = normalize(uSunDir);\n" +
    "  vec3 V = normalize(uCamPos - vWorld);\n" +
    "  if (dot(N, V) < 0.0) N = -N;\n" +
    "  float ndl = max(dot(N, L), 0.0);\n" +
    "  vec3 H = normalize(L + V);\n" +
    "  float shininess = mix(180.0, 6.0, clamp(uRoughness, 0.0, 1.0));\n" +
    "  float spec = pow(max(dot(N, H), 0.0), shininess) * (0.25 + 0.75 * (1.0 - uRoughness));\n" +
    "  vec3 ambient = mix(vec3(0.045, 0.055, 0.075), vec3(0.30, 0.37, 0.50), 0.5 + 0.5 * N.y) * 1.0;\n" +
    "  vec3 albedo = uBaseColor;\n" +
    "  vec3 color = albedo * (ambient + uSunColor * ndl * 1.05);\n" +
    "  color += uSunColor * spec * (0.35 + 0.65 * uMetallic) * smoothstep(-0.05, 0.35, ndl);\n" +
    "  float rim = pow(1.0 - max(dot(N, V), 0.0), 2.5);\n" +
    "  color += vec3(0.30, 0.55, 1.0) * rim * 0.35 * uFn;\n" +
    "  outColor = vec4(color, 1.0);\n" +
    "}\n";

  private static final String DEPTH_VERT =
    "#version 300 es\n" +
    "layout(location = 0) in vec3 aPos;\n" +
    "uniform mat4 uMvp;\n" +
    "void main() { gl_Position = uMvp * vec4(aPos, 1.0); }\n";

  private static final String DEPTH_FRAG =
    "#version 300 es\n" +
    "precision mediump float;\n" +
    "out vec4 outColor;\n" +
    "void main() { outColor = vec4(1.0); }\n";

  UnitLayer(Context context, String assetPath) {
    model = load(context, assetPath);
    program = Gl.program(UNIT_VERT, UNIT_FRAG, "unit");
    depthProgram = Gl.program(DEPTH_VERT, DEPTH_FRAG, "unit-depth");
    uMvp = Gl.uniform(program, "uMvp");
    uModel = Gl.uniform(program, "uModel");
    uBaseColor = Gl.uniform(program, "uBaseColor");
    uMetallic = Gl.uniform(program, "uMetallic");
    uRoughness = Gl.uniform(program, "uRoughness");
    uSunDir = Gl.uniform(program, "uSunDir");
    uSunColor = Gl.uniform(program, "uSunColor");
    uCamPos = Gl.uniform(program, "uCamPos");
    uFn = Gl.uniform(program, "uFn");
    uDepthMvp = Gl.uniform(depthProgram, "uMvp");
    markerProgram = Gl.program(MARKER_VERT, MARKER_FRAG, "unit-marker");
    uMarkerMvp = Gl.uniform(markerProgram, "uMvp");
    uMarkerColor = Gl.uniform(markerProgram, "uColor");
    upload();
    uploadMarker();
    Matrix.setIdentityM(world, 0);
  }

  private static Gltf load(Context context, String path) {
    try {
      return Gltf.load(context.getAssets(), path);
    } catch (Exception e) {
      throw new RuntimeException("model " + path + " could not be loaded", e);
    }
  }

  private void upload() {
    for (int n = 0; n < model.nodes.size(); n++) {
      Gltf.Node node = model.nodes.get(n);
      for (int p = 0; p < node.primitives.size(); p++) {
        Gltf.Primitive prim = node.primitives.get(p);
        int[] id = new int[3];
        GLES30.glGenBuffers(3, id, 0);
        prim.posVbo = id[0];
        prim.nrmVbo = id[1];
        prim.idxVbo = id[2];
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, prim.posVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, prim.positions.capacity() * 4, prim.positions, GLES30.GL_STATIC_DRAW);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, prim.nrmVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, prim.normals.capacity() * 4, prim.normals, GLES30.GL_STATIC_DRAW);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, prim.idxVbo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, prim.indices.capacity() * 4, prim.indices, GLES30.GL_STATIC_DRAW);
      }
    }
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    Gl.check("unit upload");
  }

  private void uploadMarker() {
    float[] ring = new float[markerVertices * 3];
    for (int i = 0; i < markerVertices; i++) {
      double a = i * Math.PI * 2.0 / (markerVertices - 1);
      ring[i * 3] = (float) Math.cos(a);
      ring[i * 3 + 1] = 0f;
      ring[i * 3 + 2] = (float) Math.sin(a);
    }
    java.nio.FloatBuffer buf = java.nio.ByteBuffer
      .allocateDirect(ring.length * 4)
      .order(java.nio.ByteOrder.nativeOrder())
      .asFloatBuffer();
    buf.put(ring).position(0);
    int[] id = new int[1];
    GLES30.glGenBuffers(1, id, 0);
    markerVbo = id[0];
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, markerVbo);
    GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, ring.length * 4, buf, GLES30.GL_STATIC_DRAW);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
  }

  /** Director's ground ring: keeps a 7 m unit findable at any orbital altitude. */
  private void drawMarker() {
    if (!showMarker) return;
    GLES30.glUseProgram(markerProgram);
    Matrix.setIdentityM(markerLocal, 0);
    float radius = boundingRadiusMetres * 1.75f;
    Matrix.scaleM(markerLocal, 0, radius, 1f, radius);
    Matrix.translateM(markerLocal, 0, 0f, 0.6f, 0f);
    Matrix.multiplyMM(tmp, 0, world, 0, markerLocal, 0);
    Matrix.multiplyMM(markerMvp, 0, viewProj, 0, tmp, 0);
    GLES30.glUniformMatrix4fv(uMarkerMvp, 1, false, markerMvp, 0);
    GLES30.glUniform4f(uMarkerColor, 1.0f, 0.74f, 0.34f, 0.85f);
    GLES30.glEnable(GLES30.GL_BLEND);
    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
    GLES30.glDepthMask(false);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, markerVbo);
    GLES30.glEnableVertexAttribArray(0);
    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0);
    GLES30.glDrawArrays(GLES30.GL_LINE_STRIP, 0, markerVertices);
    GLES30.glDisableVertexAttribArray(0);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    GLES30.glDepthMask(true);
    GLES30.glDisable(GLES30.GL_BLEND);
  }

  int triangles() {
    return model.triangles;
  }

  int nodeCount() {
    return model.nodes.size();
  }

  /** Place the unit at a real coordinate with a real heading, in world space. */
  void place(double lat, double lon, double headingDeg, float symbols) {
    this.lat = lat;
    this.lon = lon;
    this.heading = headingDeg;
    this.symbolScale = symbols;
    Geodesy.frame(lat, lon, up, east, north);
    double h = headingDeg * Geodesy.D2R;
    double s = Math.sin(h), c = Math.cos(h);
    float fx = (float) (east[0] * s + north[0] * c);
    float fy = (float) (east[1] * s + north[1] * c);
    float fz = (float) (east[2] * s + north[2] * c);
    float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
    if (fl < 1e-6f) {
      fx = north[0];
      fy = north[1];
      fz = north[2];
      fl = 1f;
    }
    forward[0] = fx / fl;
    forward[1] = fy / fl;
    forward[2] = fz / fl;
    // right = up x forward  (local +X, +Y up, +Z forward)
    float rx = up[1] * forward[2] - up[2] * forward[1];
    float ry = up[2] * forward[0] - up[0] * forward[2];
    float rz = up[0] * forward[1] - up[1] * forward[0];
    float scale = symbols / (float) Geodesy.R_METRES;
    position[0] = up[0];
    position[1] = up[1];
    position[2] = up[2];
    Matrix.setIdentityM(world, 0);
    world[0] = rx * scale;
    world[1] = ry * scale;
    world[2] = rz * scale;
    world[4] = up[0] * scale;
    world[5] = up[1] * scale;
    world[6] = up[2] * scale;
    world[8] = forward[0] * scale;
    world[9] = forward[1] * scale;
    world[10] = forward[2] * scale;
    world[12] = position[0];
    world[13] = position[1];
    world[14] = position[2];
    world[15] = 1f;
  }

  float worldRadius() {
    return boundingRadiusMetres * symbolScale / (float) Geodesy.R_METRES;
  }

  private void nodeMatrix(Gltf.Node node) {
    Matrix.setIdentityM(nodeM, 0);
    if ("turret".equals(node.name)) {
      Matrix.translateM(nodeM, 0, node.translation[0], node.translation[1], node.translation[2]);
      Matrix.rotateM(nodeM, 0, turretYaw, 0f, 1f, 0f);
    }
  }

  void drawDepth(Shadow shadow) {
    GLES30.glUseProgram(depthProgram);
    GLES30.glEnable(GLES30.GL_DEPTH_TEST);
    GLES30.glDepthMask(true);
    GLES30.glDisable(GLES30.GL_BLEND);
    for (int n = 0; n < model.nodes.size(); n++) {
      Gltf.Node node = model.nodes.get(n);
      nodeMatrix(node);
      Matrix.multiplyMM(tmp, 0, world, 0, nodeM, 0);
      Matrix.multiplyMM(mvp, 0, shadow.lightVP, 0, tmp, 0);
      GLES30.glUniformMatrix4fv(uDepthMvp, 1, false, mvp, 0);
      for (int p = 0; p < node.primitives.size(); p++) drawPrimitive(node.primitives.get(p), false);
    }
    GLES30.glDisableVertexAttribArray(1);
    GLES30.glDisableVertexAttribArray(0);
  }

  void draw(Camera cam, Look look) {
    GLES30.glUseProgram(program);
    GLES30.glEnable(GLES30.GL_DEPTH_TEST);
    GLES30.glDepthMask(true);
    GLES30.glDisable(GLES30.GL_BLEND);
    GLES30.glUniform3f(uSunDir, look.sunDir[0], look.sunDir[1], look.sunDir[2]);
    GLES30.glUniform3f(uSunColor, 1.75f, 1.62f, 1.42f);
    GLES30.glUniform3f(uCamPos, cam.eye[0], cam.eye[1], cam.eye[2]);
    GLES30.glUniform1f(uFn, 1f);
    System.arraycopy(cam.viewProj, 0, viewProj, 0, 16);

    float dx = cam.eye[0] - position[0];
    float dy = cam.eye[1] - position[1];
    float dz = cam.eye[2] - position[2];
    distanceToCamera = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);

    for (int n = 0; n < model.nodes.size(); n++) {
      Gltf.Node node = model.nodes.get(n);
      nodeMatrix(node);
      Matrix.multiplyMM(tmp, 0, world, 0, nodeM, 0);
      Matrix.multiplyMM(mvp, 0, viewProj, 0, tmp, 0);
      GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0);
      GLES30.glUniformMatrix4fv(uModel, 1, false, tmp, 0);
      for (int p = 0; p < node.primitives.size(); p++) {
        Gltf.Primitive prim = node.primitives.get(p);
        GLES30.glUniform3f(uBaseColor, prim.color[0], prim.color[1], prim.color[2]);
        GLES30.glUniform1f(uMetallic, prim.metallic);
        GLES30.glUniform1f(uRoughness, prim.roughness);
        drawPrimitive(prim, true);
      }
    }
    GLES30.glDisableVertexAttribArray(1);
    GLES30.glDisableVertexAttribArray(0);
    drawMarker();
  }

  private void drawPrimitive(Gltf.Primitive prim, boolean withNormals) {
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, prim.posVbo);
    GLES30.glEnableVertexAttribArray(0);
    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0);
    if (withNormals) {
      GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, prim.nrmVbo);
      GLES30.glEnableVertexAttribArray(1);
      GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 12, 0);
    }
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, prim.idxVbo);
    GLES30.glDrawElements(GLES30.GL_TRIANGLES, prim.indexCount, GLES30.GL_UNSIGNED_INT, 0);
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
  }

  private static final String MARKER_VERT =
    "#version 300 es\n" +
    "layout(location = 0) in vec3 aPos;\n" +
    "uniform mat4 uMvp;\n" +
    "void main() { gl_Position = uMvp * vec4(aPos, 1.0); }\n";

  private static final String MARKER_FRAG =
    "#version 300 es\n" +
    "precision mediump float;\n" +
    "uniform vec4 uColor;\n" +
    "out vec4 outColor;\n" +
    "void main() { outColor = uColor; }\n";

  /** Shadow-frustum fit around this unit: tight is cheap and crisp. */
  void fitShadow(Shadow shadow) {
    shadow.fit(position, up, forward, Math.max(worldRadius() * 1.9f, 1e-5f));
  }
}
