package studio.rakanws.atlas;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** Thin OpenGL ES 3.0 helpers. No engine dependency: shaders are plain GLSL ES. */
final class Gl {

  private static final String TAG = "ATLAS";

  private Gl() {}

  static int compile(int type, String source, String label) {
    int shader = GLES30.glCreateShader(type);
    GLES30.glShaderSource(shader, source);
    GLES30.glCompileShader(shader);
    int[] ok = new int[1];
    GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0);
    if (ok[0] == 0) {
      String log = GLES30.glGetShaderInfoLog(shader);
      GLES30.glDeleteShader(shader);
      throw new RuntimeException(label + " shader: " + log);
    }
    return shader;
  }

  static int program(String vertexSource, String fragmentSource, String label) {
    int vs = compile(GLES30.GL_VERTEX_SHADER, vertexSource, label + ".vert");
    int fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource, label + ".frag");
    int p = GLES30.glCreateProgram();
    GLES30.glAttachShader(p, vs);
    GLES30.glAttachShader(p, fs);
    GLES30.glLinkProgram(p);
    GLES30.glDeleteShader(vs);
    GLES30.glDeleteShader(fs);
    int[] ok = new int[1];
    GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
    if (ok[0] == 0) {
      String log = GLES30.glGetProgramInfoLog(p);
      GLES30.glDeleteProgram(p);
      throw new RuntimeException(label + " link: " + log);
    }
    return p;
  }

  static int uniform(int program, String name) {
    int u = GLES30.glGetUniformLocation(program, name);
    return u;
  }

  static void check(String where) {
    int e = GLES30.glGetError();
    if (e != GLES30.GL_NO_ERROR) {
      String msg = where + " glError 0x" + Integer.toHexString(e);
      Log.e(TAG, msg);
    }
  }

  static int loadTexture(AssetManager assets, String path, boolean srgb, int sampleSize) {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
    opts.inSampleSize = sampleSize;
    Bitmap bmp = null;
    InputStream in = null;
    try {
      in = assets.open(path);
      bmp = BitmapFactory.decodeStream(in, null, opts);
    } catch (IOException e) {
      throw new RuntimeException("asset missing: " + path, e);
    } finally {
      try {
        if (in != null) in.close();
      } catch (IOException ignored) {
      }
    }
    if (bmp == null) throw new RuntimeException("cannot decode: " + path);

    // Android decodes grayscale PNGs as ALPHA_8 and some RGB sources as RGB_565.
    // GLUtils rejects those configs, so every texture is uploaded from an explicit
    // pixel buffer with the matching GL format. One code path, every driver.
    Bitmap.Config cfg = bmp.getConfig();
    int width = bmp.getWidth();
    int height = bmp.getHeight();
    int internalFormat;
    int format;
    int type;
    int bytesPerPixel;
    if (cfg == Bitmap.Config.ALPHA_8) {
      internalFormat = GLES30.GL_R8;
      format = GLES30.GL_RED;
      type = GLES30.GL_UNSIGNED_BYTE;
      bytesPerPixel = 1;
    } else if (cfg == Bitmap.Config.RGB_565) {
      internalFormat = srgb ? GLES30.GL_SRGB8 : GLES30.GL_RGB8;
      format = GLES30.GL_RGB;
      type = GLES30.GL_UNSIGNED_SHORT_5_6_5;
      bytesPerPixel = 2;
    } else {
      if (cfg != Bitmap.Config.ARGB_8888) {
        Bitmap converted = bmp.copy(Bitmap.Config.ARGB_8888, false);
        if (converted == null) throw new RuntimeException("cannot convert: " + path);
        bmp.recycle();
        bmp = converted;
      }
      internalFormat = srgb ? GLES30.GL_SRGB8_ALPHA8 : GLES30.GL_RGBA8;
      format = GLES30.GL_RGBA;
      type = GLES30.GL_UNSIGNED_BYTE;
      bytesPerPixel = 4;
    }

    ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * bytesPerPixel);
    bmp.copyPixelsToBuffer(pixels);
    pixels.position(0);

    int[] tex = new int[1];
    GLES30.glGenTextures(1, tex, 0);
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
    GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, bytesPerPixel >= 4 ? 4 : 1);
    GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, type, pixels);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT);
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
    Log.i(TAG, "texture " + path + " " + width + "x" + height + " " + cfg + " fmt 0x" + Integer.toHexString(format));
    bmp.recycle();
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0);
    check("loadTexture " + path);
    return tex[0];
  }

  /** Full-screen triangle strip generated from gl_VertexID: no vertex buffer. */
  static void drawFullscreenQuad() {
    GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
  }

  static final String QUAD_VERT =
    "#version 300 es\n" +
    "out vec2 vUv;\n" +
    "void main() {\n" +
    "  vec2 p = vec2(float((gl_VertexID & 1) << 1) - 1.0, float((gl_VertexID & 2)) - 1.0);\n" +
    "  vUv = p * 0.5 + 0.5;\n" +
    "  gl_Position = vec4(p, 0.0, 1.0);\n" +
    "}\n";
}
