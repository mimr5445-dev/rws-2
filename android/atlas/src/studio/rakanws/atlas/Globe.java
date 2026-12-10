package studio.rakanws.atlas;

import android.content.Context;
import android.opengl.GLES30;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * The static Earth: one UV sphere (192 x 96), three offline textures (albedo,
 * night lights, relief) plus a water mask, vector country borders from
 * countries.bin, and a projected shadow lookup from the local shadow map.
 *
 * All of it is real geometry and GLSL ES 3.0: nothing here is a web view, an
 * image plane or a map tile.
 */
final class Globe {

  private static final int SEGMENTS = 192;
  private static final int RINGS = 96;

  final Countries countries;

  private final int earthProgram;
  private final int lineProgram;

  private final int uViewProj, uSunDir, uCamPos, uSunColor, uLightVP, uShadowOn;
  private final int uBump, uNightMix, uAtmosphere, uTexel, uShadowTexel, uMatte, uSpec;
  private final int uDay, uNightTex, uBumpTex, uWaterTex, uShadowTex;
  private final int uLineViewProj, uLineColor;

  private int sphereVbo, sphereIbo, sphereIndexCount;
  private int borderVbo, borderIbo, borderIndexCount;

  private int outlineVbo = 0;
  private int outlineVertices = 0;
  private int[] outlineStarts = new int[64];
  private int[] outlineLengths = new int[64];
  private int outlineRings = 0;

  int selected = -1;

  private static final String EARTH_VERT =
    "#version 300 es\n" +
    "layout(location = 0) in vec3 aPos;\n" +
    "layout(location = 1) in vec2 aUv;\n" +
    "uniform mat4 uViewProj;\n" +
    "out vec3 vWorld;\n" +
    "out vec2 vUv;\n" +
    "out vec3 vNormal;\n" +
    "void main() {\n" +
    "  vWorld = aPos;\n" +
    "  vUv = aUv;\n" +
    "  vNormal = normalize(aPos);\n" +
    "  gl_Position = uViewProj * vec4(aPos, 1.0);\n" +
    "}\n";

  private static final String EARTH_FRAG =
    "#version 300 es\n" +
    "precision highp float;\n" +
    "in vec3 vWorld;\n" +
    "in vec2 vUv;\n" +
    "in vec3 vNormal;\n" +
    "uniform sampler2D uDay;\n" +
    "uniform sampler2D uNightTex;\n" +
    "uniform sampler2D uBumpTex;\n" +
    "uniform sampler2D uWaterTex;\n" +
    "uniform sampler2D uShadowTex;\n" +
    "uniform vec3 uSunDir;\n" +
    "uniform vec3 uSunColor;\n" +
    "uniform vec3 uCamPos;\n" +
    "uniform mat4 uLightVP;\n" +
    "uniform float uShadowOn;\n" +
    "uniform float uBump;\n" +
    "uniform float uNightMix;\n" +
    "uniform float uMatte;\n" +
    "uniform float uSpec;\n" +
    "uniform float uAtmosphere;\n" +
    "uniform float uTexel;\n" +
    "uniform float uShadowTexel;\n" +
    "out vec4 outColor;\n" +
    "float shadowAt(vec3 world) {\n" +
    "  if (uShadowOn < 0.5) return 1.0;\n" +
    "  vec4 clip = uLightVP * vec4(world, 1.0);\n" +
    "  if (clip.w <= 0.0) return 1.0;\n" +
    "  vec3 sc = clip.xyz / clip.w * 0.5 + 0.5;\n" +
    "  if (sc.x < 0.004 || sc.x > 0.996 || sc.y < 0.004 || sc.y > 0.996 || sc.z > 1.0) return 1.0;\n" +
    "  float bias = 0.0022;\n" +
    "  float sum = 0.0;\n" +
    "  for (int i = -1; i <= 1; i++) {\n" +
    "    for (int j = -1; j <= 1; j++) {\n" +
    "      float d = texture(uShadowTex, sc.xy + vec2(float(i), float(j)) * uShadowTexel).r;\n" +
    "      sum += (sc.z - bias <= d) ? 1.0 : 0.0;\n" +
    "    }\n" +
    "  }\n" +
    "  return sum / 9.0;\n" +
    "}\n" +
    "void main() {\n" +
    "  vec3 N = normalize(vNormal);\n" +
    "  vec3 L = normalize(uSunDir);\n" +
    "  vec3 V = normalize(uCamPos - vWorld);\n" +
    "  vec3 T = cross(vec3(0.0, 1.0, 0.0), N);\n" +
    "  T = length(T) < 1e-4 ? vec3(1.0, 0.0, 0.0) : normalize(T);\n" +
    "  vec3 B = normalize(cross(N, T));\n" +
    "  float h0 = texture(uBumpTex, vUv).r;\n" +
    "  float hu = texture(uBumpTex, vUv + vec2(uTexel, 0.0)).r;\n" +
    "  float hv = texture(uBumpTex, vUv + vec2(0.0, uTexel * 2.0)).r;\n" +
    "  vec3 Nb = normalize(N - T * (hu - h0) * uBump * 11.0 - B * (hv - h0) * uBump * 11.0);\n" +
    "  Nb = normalize(mix(N, Nb, 0.55));\n" +
    "  float ndl = max(dot(Nb, L), 0.0);\n" +
    "  vec3 albedo = texture(uDay, vUv).rgb;\n" +
    "  float water = smoothstep(0.30, 0.72, texture(uWaterTex, vUv).r);\n" +
    "  float sh = shadowAt(vWorld);\n" +
    "  vec3 H = normalize(L + V);\n" +
    "  if (uMatte > 0.5) { outColor = vec4(albedo, 1.0); return; }\n" +
    "  float gloss = mix(24.0, 120.0, water);\n" +
    "  vec3 Nspec = mix(N, Nb, 1.0 - water);\n" +
    "  float spec = pow(max(dot(Nspec, H), 0.0), gloss) * water * uSpec;\n" +
    "  spec *= smoothstep(0.10, 0.55, dot(N, V));\n" +
    "  float direct = smoothstep(-0.10, 0.20, dot(N, L));\n" +
    "  vec3 ambient = mix(vec3(0.014, 0.022, 0.040), vec3(0.24, 0.30, 0.42), 0.5 + 0.5 * N.y) * 0.60;\n" +
    "  vec3 color = albedo * (ambient + uSunColor * ndl * direct * sh);\n" +
    "  color += uSunColor * spec * sh * 0.30;\n" +
    "  color += texture(uNightTex, vUv).rgb * (1.0 - direct) * uNightMix;\n" +
    "  float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0);\n" +
    "  color += vec3(0.24, 0.47, 0.96) * rim * uAtmosphere * (0.30 + 0.70 * direct) * sh;\n" +
    "  outColor = vec4(color, 1.0);\n" +
    "}\n";

  private static final String LINE_VERT =
    "#version 300 es\n" +
    "layout(location = 0) in vec3 aPos;\n" +
    "uniform mat4 uViewProj;\n" +
    "void main() { gl_Position = uViewProj * vec4(aPos, 1.0); }\n";

  private static final String LINE_FRAG =
    "#version 300 es\n" +
    "precision mediump float;\n" +
    "uniform vec4 uColor;\n" +
    "out vec4 outColor;\n" +
    "void main() { outColor = uColor; }\n";

  Globe(Context context) {
    countries = loadCountries(context);
    earthProgram = Gl.program(EARTH_VERT, EARTH_FRAG, "earth");
    lineProgram = Gl.program(LINE_VERT, LINE_FRAG, "line");
    uViewProj = Gl.uniform(earthProgram, "uViewProj");
    uSunDir = Gl.uniform(earthProgram, "uSunDir");
    uSunColor = Gl.uniform(earthProgram, "uSunColor");
    uCamPos = Gl.uniform(earthProgram, "uCamPos");
    uLightVP = Gl.uniform(earthProgram, "uLightVP");
    uShadowOn = Gl.uniform(earthProgram, "uShadowOn");
    uBump = Gl.uniform(earthProgram, "uBump");
    uNightMix = Gl.uniform(earthProgram, "uNightMix");
    uMatte = Gl.uniform(earthProgram, "uMatte");
    uSpec = Gl.uniform(earthProgram, "uSpec");
    uAtmosphere = Gl.uniform(earthProgram, "uAtmosphere");
    uTexel = Gl.uniform(earthProgram, "uTexel");
    uShadowTexel = Gl.uniform(earthProgram, "uShadowTexel");
    uDay = Gl.uniform(earthProgram, "uDay");
    uNightTex = Gl.uniform(earthProgram, "uNightTex");
    uBumpTex = Gl.uniform(earthProgram, "uBumpTex");
    uWaterTex = Gl.uniform(earthProgram, "uWaterTex");
    uShadowTex = Gl.uniform(earthProgram, "uShadowTex");
    uLineViewProj = Gl.uniform(lineProgram, "uViewProj");
    uLineColor = Gl.uniform(lineProgram, "uColor");

    dayTex = Gl.loadTexture(context.getAssets(), "earth_day.jpg", true, 2);
    nightTex = Gl.loadTexture(context.getAssets(), "earth_night.jpg", true, 2);
    bumpTex = Gl.loadTexture(context.getAssets(), "earth_bump.png", false, 1);
    waterTex = Gl.loadTexture(context.getAssets(), "earth_water.png", false, 2);

    buildSphere();
    buildBorders();
    Gl.check("globe init");
  }

  private static Countries loadCountries(Context context) {
    try {
      return Countries.load(context.getAssets());
    } catch (Exception e) {
      throw new RuntimeException("countries.bin could not be loaded", e);
    }
  }

  private final int dayTex, nightTex, bumpTex, waterTex;

  private void buildSphere() {
    int vCount = (SEGMENTS + 1) * (RINGS + 1);
    float[] verts = new float[vCount * 5];
    int[] idx = new int[SEGMENTS * RINGS * 6];
    int v = 0;
    for (int j = 0; j <= RINGS; j++) {
      double lat = 90.0 - 180.0 * j / RINGS;
      for (int i = 0; i <= SEGMENTS; i++) {
        double lon = -180.0 + 360.0 * i / SEGMENTS;
        float[] p = Geodesy.latLonToUnit(lat, lon);
        verts[v * 5] = p[0];
        verts[v * 5 + 1] = p[1];
        verts[v * 5 + 2] = p[2];
        verts[v * 5 + 3] = (float) i / SEGMENTS;
        verts[v * 5 + 4] = 1f - (float) j / RINGS;
        v++;
      }
    }
    int t = 0;
    for (int j = 0; j < RINGS; j++) {
      for (int i = 0; i < SEGMENTS; i++) {
        int a = j * (SEGMENTS + 1) + i;
        int b = a + SEGMENTS + 1;
        idx[t++] = a;
        idx[t++] = b;
        idx[t++] = a + 1;
        idx[t++] = a + 1;
        idx[t++] = b;
        idx[t++] = b + 1;
      }
    }
    sphereIndexCount = t;
    sphereVbo = uploadFloat(verts);
    sphereIbo = uploadInt(idx);
  }

  private void buildBorders() {
    borderVbo = uploadFloat(countries.borderVertices);
    borderIbo = uploadInt(countries.borderIndices);
    borderIndexCount = countries.borderIndices.length;
  }

  private static int uploadFloat(float[] data) {
    FloatBuffer buf = ByteBuffer.allocateDirect(data.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    buf.put(data).position(0);
    int[] id = new int[1];
    GLES30.glGenBuffers(1, id, 0);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, id[0]);
    GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.length * 4, buf, GLES30.GL_STATIC_DRAW);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    return id[0];
  }

  private static int uploadInt(int[] data) {
    IntBuffer buf = ByteBuffer.allocateDirect(data.length * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
    buf.put(data).position(0);
    int[] id = new int[1];
    GLES30.glGenBuffers(1, id, 0);
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, id[0]);
    GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, data.length * 4, buf, GLES30.GL_STATIC_DRAW);
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    return id[0];
  }

  void drawEarth(Camera cam, Look look, Shadow shadow) {
    GLES30.glEnable(GLES30.GL_DEPTH_TEST);
    GLES30.glDepthMask(true);
    GLES30.glDisable(GLES30.GL_BLEND);
    GLES30.glUseProgram(earthProgram);

    GLES30.glUniformMatrix4fv(uViewProj, 1, false, cam.viewProj, 0);
    GLES30.glUniform3f(uSunDir, look.sunDir[0], look.sunDir[1], look.sunDir[2]);
    GLES30.glUniform3f(uSunColor, 1.75f, 1.62f, 1.42f);
    GLES30.glUniform3f(uCamPos, cam.eye[0], cam.eye[1], cam.eye[2]);
    GLES30.glUniformMatrix4fv(uLightVP, 1, false, shadow.lightVP, 0);
    GLES30.glUniform1f(uShadowOn, look.shadows ? 1f : 0f);
    GLES30.glUniform1f(uBump, look.bump);
    GLES30.glUniform1f(uNightMix, look.night);
    GLES30.glUniform1f(uMatte, look.matte ? 1f : 0f);
    GLES30.glUniform1f(uSpec, look.specular);
    GLES30.glUniform1f(uAtmosphere, look.atmosphere);
    GLES30.glUniform1f(uTexel, 1f / 2048f);
    GLES30.glUniform1f(uShadowTexel, 1f / Shadow.SIZE);

    bindTexture(0, dayTex, uDay);
    bindTexture(1, nightTex, uNightTex);
    bindTexture(2, bumpTex, uBumpTex);
    bindTexture(3, waterTex, uWaterTex);
    bindTexture(4, shadow.depthTexture(), uShadowTex);

    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, sphereVbo);
    GLES30.glEnableVertexAttribArray(0);
    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 20, 0);
    GLES30.glEnableVertexAttribArray(1);
    GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 20, 12);
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, sphereIbo);
    GLES30.glDrawElements(GLES30.GL_TRIANGLES, sphereIndexCount, GLES30.GL_UNSIGNED_INT, 0);
    GLES30.glDisableVertexAttribArray(1);
    GLES30.glDisableVertexAttribArray(0);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
  }

  private void bindTexture(int unit, int tex, int sampler) {
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
    GLES30.glUniform1i(sampler, unit);
  }

  void drawBorders(Camera cam, Look look) {
    if (!look.borders) return;
    drawLines(cam, borderVbo, borderIbo, borderIndexCount, GLES30.GL_LINES, 0.42f, 0.60f, 0.82f, 0.55f);
  }

  private void drawLines(Camera cam, int vbo, int ibo, int count, int mode, float r, float g, float b, float a) {
    GLES30.glUseProgram(lineProgram);
    GLES30.glUniformMatrix4fv(uLineViewProj, 1, false, cam.viewProj, 0);
    GLES30.glUniform4f(uLineColor, r, g, b, a);
    GLES30.glEnable(GLES30.GL_BLEND);
    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
    GLES30.glDepthMask(false);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
    GLES30.glEnableVertexAttribArray(0);
    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0);
    if (ibo != 0) {
      GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo);
      GLES30.glDrawElements(mode, count, GLES30.GL_UNSIGNED_INT, 0);
      GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0);
    } else {
      GLES30.glDrawArrays(mode, 0, count);
    }
    GLES30.glDisableVertexAttribArray(0);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    GLES30.glDepthMask(true);
    GLES30.glDisable(GLES30.GL_BLEND);
  }

  void drawSelection(Camera cam) {
    if (selected < 0 || outlineVbo == 0) return;
    GLES30.glUseProgram(lineProgram);
    GLES30.glUniformMatrix4fv(uLineViewProj, 1, false, cam.viewProj, 0);
    GLES30.glUniform4f(uLineColor, 1.0f, 0.72f, 0.32f, 0.95f);
    GLES30.glEnable(GLES30.GL_BLEND);
    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
    GLES30.glDepthMask(false);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, outlineVbo);
    GLES30.glEnableVertexAttribArray(0);
    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, 0);
    for (int r = 0; r < outlineRings; r++) {
      GLES30.glDrawArrays(GLES30.GL_LINE_STRIP, outlineStarts[r], outlineLengths[r]);
    }
    GLES30.glDisableVertexAttribArray(0);
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
    GLES30.glDepthMask(true);
    GLES30.glDisable(GLES30.GL_BLEND);
  }

  void select(int country) {
    selected = country;
    if (outlineVbo != 0) {
      GLES30.glDeleteBuffers(1, new int[] { outlineVbo }, 0);
      outlineVbo = 0;
    }
    outlineVertices = 0;
    outlineRings = 0;
    if (country < 0) return;
    if (outlineStarts.length < countries.ringLength[country]) {
      outlineStarts = new int[countries.ringLength[country] + 8];
      outlineLengths = new int[countries.ringLength[country] + 8];
    }
    int[] starts = new int[countries.ringLength[country] + 1];
    int[] lengths = new int[countries.ringLength[country] + 1];
    float[] data = countries.outlineFor(country, starts, lengths);
    if (data == null) return;
    outlineStarts = starts;
    outlineLengths = lengths;
    outlineRings = countries.ringLength[country];
    outlineVertices = data.length / 3;
    outlineVbo = uploadFloat(data);
  }
}
