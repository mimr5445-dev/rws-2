package studio.rakanws.atlas;

import android.opengl.GLES30;

/** Cinematic look controls. Everything the director can change per shot lives here. */
final class Look {

  float sunAzimuth = 32f;     // degrees, 0 = +X (longitude 0), clockwise seen from north
  float sunElevation = 41f;   // degrees above the horizon
  float bump = 0.55f;         // relief strength of the terrain normal
  float night = 0.95f;        // night-lights contribution
  float atmosphere = 1.0f;    // rim light strength
  float exposure = 1.06f;
  float symbolScale = 12000f; // metres of real size -> metres of symbolic size
  boolean borders = true;
  boolean shadows = true;
  boolean post = true;        // filmic composite; off = raw scene blit
  float bloom = 0.55f;
  float vignette = 0.30f;
  float specular = 1f;        // ocean sun glint weight
  boolean matte = false;      // albedo only, for stage isolation
  boolean autoOrbit = false;
  boolean followUnit = false;
  boolean cinematicDrift = false;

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
