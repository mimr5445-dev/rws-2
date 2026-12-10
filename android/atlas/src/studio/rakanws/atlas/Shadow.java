package studio.rakanws.atlas;

import android.opengl.GLES30;
import android.opengl.Matrix;

/**
 * Local shadow pass: one 1024² depth map fitted around the unit under the sun.
 *
 * A planet-wide shadow map would be useless on a phone (and on any GPU), so the
 * caster is rendered in a tight orthographic frustum and the globe shader projects
 * its own world position into the same frustum. The shadow therefore lands exactly
 * under the unit, and cost stays flat as the planet grows.
 */
final class Shadow {

  static final int SIZE = 1024;

  final float[] lightVP = new float[16];
  private final float[] view = new float[16];
  private final float[] projection = new float[16];
  private final float[] eye = new float[3];

  private int fbo;
  private int depthTex;

  Shadow() {
    int[] tex = new int[1];
    GLES30.glGenTextures(1, tex, 0);
    depthTex = tex[0];
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex);
    GLES30.glTexImage2D(
      GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, SIZE, SIZE, 0,
      GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null
    );
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0);

    int[] fb = new int[1];
    GLES30.glGenFramebuffers(1, fb, 0);
    fbo = fb[0];
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
    GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, depthTex, 0);
    GLES30.glDrawBuffers(1, new int[] { GLES30.GL_NONE }, 0);
    GLES30.glReadBuffer(GLES30.GL_NONE);
    int status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER);
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
      throw new RuntimeException("shadow framebuffer incomplete: 0x" + Integer.toHexString(status));
    }
    Matrix.setIdentityM(lightVP, 0);
  }

  int depthTexture() {
    return depthTex;
  }

  void fit(float[] center, float[] up, float[] forward, float extent) {
    float height = extent * 4f;
    eye[0] = center[0] + up[0] * height;
    eye[1] = center[1] + up[1] * height;
    eye[2] = center[2] + up[2] * height;
    Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], center[0], center[1], center[2], forward[0], forward[1], forward[2]);
    Matrix.orthoM(projection, 0, -extent, extent, -extent, extent, height * 0.05f, height * 1.2f);
    Matrix.multiplyMM(lightVP, 0, projection, 0, view, 0);
  }

  void begin() {
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
    GLES30.glViewport(0, 0, SIZE, SIZE);
    GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);
    GLES30.glEnable(GLES30.GL_DEPTH_TEST);
  }

  void end(int screenWidth, int screenHeight) {
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
    GLES30.glViewport(0, 0, screenWidth, screenHeight);
  }
}
