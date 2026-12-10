package studio.rakanws.atlas;

import android.opengl.GLES30;

/** Cinematic look controls. Everything the director can change per shot lives here. */
final class Look {

  float sunAzimuth = 236f;    // degrees, 0 = +X (longitude 0), clockwise seen from north
  float sunElevation = 27f;   // degrees above the horizon
  float bump = 0.55f;         // relief strength of the terrain normal
  float night = 0.85f;        // night-lights contribution
  float atmosphere = 1.0f;    // rim light strength
  float exposure = 1.08f;
  float symbolScale = 9000f;  // metres of real size -> metres of symbolic size
  boolean borders = true;
  boolean shadows = true;
  boolean autoOrbit = false;
  boolean followUnit = false;

  final float[] sunDir = new float[3];

  void refresh() {
    double az = sunAzimuth * Geodesy.D2R;
    double el = sunElevation * Geodesy.D2R;
    double ce = Math.cos(el);
    float x = (float) (ce * Math.cos(az));
    float y = (float) Math.sin(el);
    float z = (float) (ce * Math.sin(az));
    float len = (float) Math.sqrt(x * x + y * y + z * z);
    sunDir[0] = x / len;
    sunDir[1] = y / len;
    sunDir[2] = z / len;
  }
}
