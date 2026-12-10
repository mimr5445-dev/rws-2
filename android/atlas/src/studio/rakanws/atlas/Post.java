package studio.rakanws.atlas;

import android.opengl.GLES30;
import android.util.Log;

/**
 * Offscreen scene target + bloom + filmic composite.
 *
 * The scene is rendered into a texture rather than straight to the screen. That is
 * not decoration: the export pipeline (phase 2) reads that same target on a
 * deterministic clock, so what a director previews is exactly what gets encoded.
 * HDR (RGBA16F) is used when the driver advertises half-float render targets and
 * falls back to RGBA8 otherwise.
 */
final class Post {

  private int width, height;
  private int bloomWidth, bloomHeight;
  private boolean hdr;

  private int sceneFbo, sceneTex, depthRb;
  private int brightFbo, brightTex;
  private int blurFbo, blurTex;

  private int brightProgram, blurProgram, compositeProgram;
  private int uBrightScene, uThreshold;
  private int uBlurTex, uBlurDir, uBlurTexel;
  private int uCompositeScene, uCompositeBloom, uExposure, uBloom, uVignette, uTime;

  Post() {
    brightProgram = Gl.program(Gl.QUAD_VERT, BRIGHT_FRAG, "bright");
    blurProgram = Gl.program(Gl.QUAD_VERT, BLUR_FRAG, "blur");
    compositeProgram = Gl.program(Gl.QUAD_VERT, COMPOSITE_FRAG, "composite");
    uBrightScene = Gl.uniform(brightProgram, "uSceneTex");
    uThreshold = Gl.uniform(brightProgram, "uThreshold");
    uBlurTex = Gl.uniform(blurProgram, "uTex");
    uBlurDir = Gl.uniform(blurProgram, "uDir");
    uBlurTexel = Gl.uniform(blurProgram, "uTexel");
    uCompositeScene = Gl.uniform(compositeProgram, "uSceneTex");
    uCompositeBloom = Gl.uniform(compositeProgram, "uBloomTex");
    uExposure = Gl.uniform(compositeProgram, "uExposure");
    uBloom = Gl.uniform(compositeProgram, "uBloom");
    uVignette = Gl.uniform(compositeProgram, "uVignette");
    uTime = Gl.uniform(compositeProgram, "uTime");

    String ext = GLES30.glGetString(GLES30.GL_EXTENSIONS);
    String version = GLES30.glGetString(GLES30.GL_VERSION);
    boolean halfFloat =
      (ext != null && ext.contains("GL_EXT_color_buffer_half_float")) ||
      (version != null && version.contains("3.2"));
    hdr = halfFloat;
    Log.i("ATLAS", "offscreen target: " + (hdr ? "RGBA16F" : "RGBA8"));
  }

  boolean hdr() {
    return hdr;
  }

  void resize(int w, int h) {
    if (w <= 0 || h <= 0) return;
    if (w == width && h == height) return;
    releaseTargets();
    width = w;
    height = h;
    bloomWidth = Math.max(1, w / 4);
    bloomHeight = Math.max(1, h / 4);

    int internalFormat = hdr ? GLES30.GL_RGBA16F : GLES30.GL_RGBA8;
    int type = hdr ? GLES30.GL_HALF_FLOAT : GLES30.GL_UNSIGNED_BYTE;

    sceneTex = colorTexture(w, h, internalFormat, type);
    depthRb = renderbuffer(w, h);
    int[] fb = new int[1];
    GLES30.glGenFramebuffers(1, fb, 0);
    sceneFbo = fb[0];
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo);
    GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, sceneTex, 0);
    GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, depthRb);
    checkFbo("scene", fb[0]);

    brightTex = colorTexture(bloomWidth, bloomHeight, internalFormat, type);
    GLES30.glGenFramebuffers(1, fb, 0);
    brightFbo = fb[0];
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, brightFbo);
    GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, brightTex, 0);
    checkFbo("bright", fb[0]);

    blurTex = colorTexture(bloomWidth, bloomHeight, internalFormat, type);
    GLES30.glGenFramebuffers(1, fb, 0);
    blurFbo = fb[0];
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, blurFbo);
    GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, blurTex, 0);
    checkFbo("blur", fb[0]);

    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    Log.i("ATLAS", "post targets " + w + "x" + h + " bloom " + bloomWidth + "x" + bloomHeight);
  }

  private void checkFbo(String label, int id) {
    int status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER);
    if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
      throw new RuntimeException(label + " framebuffer incomplete: 0x" + Integer.toHexString(status));
    }
  }

  private int colorTexture(int w, int h, int internalFormat, int type) {
    int[] tex = new int[1];
    GLES30.glGenTextures(1, tex, 0);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
    GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, w, h, 0, GLES30.GL_RGBA, type, null);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0);
    return tex[0];
  }

  private int renderbuffer(int w, int h) {
    int[] rb = new int[1];
    GLES30.glGenRenderbuffers(1, rb, 0);
    GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rb[0]);
    GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, w, h);
    GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, 0);
    return rb[0];
  }

  void beginScene() {
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, sceneFbo);
    GLES30.glViewport(0, 0, width, height);
    GLES30.glClearColor(0f, 0f, 0f, 1f);
    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
    GLES30.glEnable(GLES30.GL_DEPTH_TEST);
    GLES30.glDepthFunc(GLES30.GL_LEQUAL);
  }

  void endScene() {
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
  }

  /** Bright pass + separable blur + filmic composite onto the screen target. */
  void composite(float exposure, float bloomStrength, float vignette, float time) {
    GLES30.glDisable(GLES30.GL_DEPTH_TEST);
    GLES30.glDepthMask(false);
    GLES30.glDisable(GLES30.GL_BLEND);

    // 1. bright pass at quarter resolution
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, brightFbo);
    GLES30.glViewport(0, 0, bloomWidth, bloomHeight);
    GLES30.glUseProgram(brightProgram);
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneTex);
    GLES30.glUniform1i(uBrightScene, 0);
    GLES30.glUniform1f(uThreshold, 0.85f);
    Gl.drawFullscreenQuad();

    // 2. horizontal blur bright -> blur
    blur(brightTex, blurFbo, 1f, 0f);
    // 3. vertical blur blur -> bright
    blur(blurTex, brightFbo, 0f, 1f);

    // 4. composite
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    GLES30.glViewport(0, 0, width, height);
    GLES30.glUseProgram(compositeProgram);
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneTex);
    GLES30.glUniform1i(uCompositeScene, 0);
    GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brightTex);
    GLES30.glUniform1i(uCompositeBloom, 1);
    GLES30.glUniform1f(uExposure, exposure);
    GLES30.glUniform1f(uBloom, bloomStrength);
    GLES30.glUniform1f(uVignette, vignette);
    GLES30.glUniform1f(uTime, time);
    Gl.drawFullscreenQuad();
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
    GLES30.glDepthMask(true);
  }

  private void blur(int sourceTex, int targetFbo, float dx, float dy) {
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFbo);
    GLES30.glViewport(0, 0, bloomWidth, bloomHeight);
    GLES30.glUseProgram(blurProgram);
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTex);
    GLES30.glUniform1i(uBlurTex, 0);
    GLES30.glUniform2f(uBlurDir, dx, dy);
    GLES30.glUniform2f(uBlurTexel, 1f / bloomWidth, 1f / bloomHeight);
    Gl.drawFullscreenQuad();
  }

  private void releaseTargets() {
    if (sceneFbo != 0) {
      GLES30.glDeleteFramebuffers(1, new int[] { sceneFbo }, 0);
      GLES30.glDeleteFramebuffers(1, new int[] { brightFbo }, 0);
      GLES30.glDeleteFramebuffers(1, new int[] { blurFbo }, 0);
      GLES30.glDeleteTextures(1, new int[] { sceneTex }, 0);
      GLES30.glDeleteTextures(1, new int[] { brightTex }, 0);
      GLES30.glDeleteTextures(1, new int[] { blurTex }, 0);
      GLES30.glDeleteRenderbuffers(1, new int[] { depthRb }, 0);
      sceneFbo = 0;
    }
  }

  private static final String BRIGHT_FRAG =
    "#version 300 es\n" +
    "precision mediump float;\n" +
    "in vec2 vUv;\n" +
    "out vec4 outColor;\n" +
    "uniform sampler2D uSceneTex;\n" +
    "uniform float uThreshold;\n" +
    "void main() {\n" +
    "  vec3 c = texture(uSceneTex, vUv).rgb;\n" +
    "  float l = max(max(c.r, c.g), c.b);\n" +
    "  float k = smoothstep(uThreshold, uThreshold + 0.55, l);\n" +
    "  outColor = vec4(c * k, 1.0);\n" +
    "}\n";

  private static final String BLUR_FRAG =
    "#version 300 es\n" +
    "precision mediump float;\n" +
    "in vec2 vUv;\n" +
    "out vec4 outColor;\n" +
    "uniform sampler2D uTex;\n" +
    "uniform vec2 uDir;\n" +
    "uniform vec2 uTexel;\n" +
    "void main() {\n" +
    "  vec2 o = uDir * uTexel;\n" +
    "  vec3 c = texture(uTex, vUv).rgb * 0.227027;\n" +
    "  c += texture(uTex, vUv + o * 1.384615).rgb * 0.316216;\n" +
    "  c += texture(uTex, vUv - o * 1.384615).rgb * 0.316216;\n" +
    "  c += texture(uTex, vUv + o * 3.230769).rgb * 0.070270;\n" +
    "  c += texture(uTex, vUv - o * 3.230769).rgb * 0.070270;\n" +
    "  outColor = vec4(c, 1.0);\n" +
    "}\n";

  private static final String COMPOSITE_FRAG =
    "#version 300 es\n" +
    "precision mediump float;\n" +
    "in vec2 vUv;\n" +
    "out vec4 outColor;\n" +
    "uniform sampler2D uSceneTex;\n" +
    "uniform sampler2D uBloomTex;\n" +
    "uniform float uExposure;\n" +
    "uniform float uBloom;\n" +
    "uniform float uVignette;\n" +
    "uniform float uTime;\n" +
    "vec3 aces(vec3 x) {\n" +
    "  return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);\n" +
    "}\n" +
    "void main() {\n" +
    "  vec3 c = texture(uSceneTex, vUv).rgb * uExposure;\n" +
    "  c += texture(uBloomTex, vUv).rgb * uBloom;\n" +
    "  c = aces(c);\n" +
    "  c = pow(c, vec3(1.0 / 2.2));\n" +
    "  vec2 q = vUv - 0.5;\n" +
    "  c *= 1.0 - dot(q, q) * uVignette;\n" +
    "  float n = fract(sin(dot(vUv * vec2(1341.0, 713.0) + uTime, vec2(12.9898, 78.233))) * 43758.5453);\n" +
    "  c += (n - 0.5) * 0.010;\n" +
    "  outColor = vec4(c, 1.0);\n" +
    "}\n";
}
