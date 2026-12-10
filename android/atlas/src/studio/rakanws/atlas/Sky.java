package studio.rakanws.atlas;

import android.opengl.GLES30;

/**
 * Deep-space backdrop with an analytic atmospheric limb and a procedural star
 * field, rendered as a single full-screen triangle strip. This is the only pass
 * that touches every pixel without depth, so it stays cheap on mobile.
 */
final class Sky {

  private final int program;
  private final int uInvViewProj, uSunDir, uCamPos;

  private static final String VERT = Gl.QUAD_VERT;

  private static final String FRAG =
    "#version 300 es\n" +
    "precision highp float;\n" +
    "in vec2 vUv;\n" +
    "out vec4 outColor;\n" +
    "uniform mat4 uInvViewProj;\n" +
    "uniform vec3 uSunDir;\n" +
    "uniform vec3 uCamPos;\n" +
    "float hash(vec3 p) {\n" +
    "  p = fract(p * 0.3183099 + vec3(0.1, 0.2, 0.3));\n" +
    "  p *= 17.0;\n" +
    "  return fract(p.x * p.y * p.z * (p.x + p.y + p.z));\n" +
    "}\n" +
    "void main() {\n" +
    "  vec2 ndc = vUv * 2.0 - 1.0;\n" +
    "  vec4 a = uInvViewProj * vec4(ndc, -1.0, 1.0);\n" +
    "  vec4 b = uInvViewProj * vec4(ndc, 1.0, 1.0);\n" +
    "  vec3 rd = normalize(b.xyz / b.w - a.xyz / a.w);\n" +
    "  float horizon = clamp(rd.y * 0.5 + 0.5, 0.0, 1.0);\n" +
    "  vec3 col = mix(vec3(0.0015, 0.003, 0.007), vec3(0.012, 0.022, 0.05), horizon);\n" +
    "  float sd = max(dot(rd, uSunDir), 0.0);\n" +
    "  col += vec3(1.0, 0.86, 0.64) * pow(sd, 420.0) * 6.0;\n" +
    "  col += vec3(0.55, 0.32, 0.16) * pow(sd, 14.0) * 0.22;\n" +
    "  float impact = length(cross(rd, uCamPos));\n" +
    "  float limb = exp(-max(impact - 1.0, 0.0) * 5.5);\n" +
    "  float sunSide = smoothstep(-0.4, 0.5, dot(rd, uSunDir));\n" +
    "  col += vec3(0.20, 0.44, 0.98) * limb * (0.20 + 0.80 * sunSide) * 1.05;\n" +
    "  vec3 cell = floor(rd * 230.0);\n" +
    "  float h = hash(cell);\n" +
    "  float star = step(0.9968, h) * pow(hash(cell + 3.7), 8.0) * 4.0;\n" +
    "  col += vec3(0.85, 0.9, 1.0) * star * (1.0 - limb) * (1.0 - sunSide);\n" +
    "  outColor = vec4(col, 1.0);\n" +
    "}\n";

  Sky() {
    program = Gl.program(VERT, FRAG, "sky");
    uInvViewProj = Gl.uniform(program, "uInvViewProj");
    uSunDir = Gl.uniform(program, "uSunDir");
    uCamPos = Gl.uniform(program, "uCamPos");
  }

  void draw(Camera cam, Look look) {
    GLES30.glDisable(GLES30.GL_DEPTH_TEST);
    GLES30.glDepthMask(false);
    GLES30.glUseProgram(program);
    GLES30.glUniformMatrix4fv(uInvViewProj, 1, false, cam.invViewProj, 0);
    GLES30.glUniform3f(uSunDir, look.sunDir[0], look.sunDir[1], look.sunDir[2]);
    GLES30.glUniform3f(uCamPos, cam.eye[0], cam.eye[1], cam.eye[2]);
    Gl.drawFullscreenQuad();
    GLES30.glDepthMask(true);
    GLES30.glEnable(GLES30.GL_DEPTH_TEST);
  }
}
