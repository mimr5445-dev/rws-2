package studio.rakanws.atlas;

import android.opengl.GLES30;
import android.util.Log;
import android.content.res.AssetManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Minimal glTF 2.0 binary (.glb) reader covering the subset the asset library
 * needs today: indexed triangle primitives with POSITION / NORMAL, PBR metallic
 * factors, and node translations (so articulated parts can animate).
 *
 * Kept deliberately small and dependency-free. When the library grows to skinned
 * units and texture maps this becomes a native decoder, but the scene contract
 * (nodes -> primitives -> material) stays the same.
 */
final class Gltf {

  static final class Primitive {
    int posVbo, nrmVbo, idxVbo;
    int indexCount;
    float[] color = { 0.5f, 0.55f, 0.45f, 1f };
    float metallic = 0.3f;
    float roughness = 0.6f;
    FloatBuffer positions;
    FloatBuffer normals;
    IntBuffer indices;
  }

  static final class Node {
    String name = "";
    float[] translation = { 0f, 0f, 0f };
    final List<Primitive> primitives = new ArrayList<Primitive>();
  }

  final List<Node> nodes = new ArrayList<Node>();
  int triangles;
  String generator = "";

  static Gltf load(AssetManager assets, String path) throws Exception {
    byte[] all = readAll(assets.open(path));
    ByteBuffer bb = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
    if (bb.getInt() != 0x46546c67) throw new IOException(path + ": not a GLB");
    int version = bb.getInt();
    bb.getInt(); // total length
    int jsonLen = bb.getInt();
    bb.getInt(); // JSON chunk type
    if (version != 2) throw new IOException(path + ": unsupported glTF version " + version);
    byte[] jsonBytes = new byte[jsonLen];
    bb.get(jsonBytes);
    int binLen = bb.getInt();
    bb.getInt(); // BIN chunk type
    ByteBuffer bin = bb.slice().order(ByteOrder.LITTLE_ENDIAN);
    if (bin.remaining() < binLen) throw new IOException(path + ": truncated BIN chunk");

    JSONObject root = new JSONObject(new String(jsonBytes, "UTF-8"));
    JSONArray views = root.optJSONArray("bufferViews");
    JSONArray accessors = root.optJSONArray("accessors");
    JSONArray meshes = root.optJSONArray("meshes");
    JSONArray materials = root.optJSONArray("materials");
    JSONArray nodesJson = root.optJSONArray("nodes");
    if (views == null || accessors == null || meshes == null || nodesJson == null) {
      throw new IOException(path + ": incomplete glTF");
    }

    Gltf g = new Gltf();
    JSONObject asset = root.optJSONObject("asset");
    if (asset != null) g.generator = asset.optString("generator", "");

    for (int i = 0; i < nodesJson.length(); i++) {
      JSONObject n = nodesJson.getJSONObject(i);
      if (!n.has("mesh")) continue;
      Node node = new Node();
      node.name = n.optString("name", "node" + i);
      JSONArray tr = n.optJSONArray("translation");
      if (tr != null) {
        for (int k = 0; k < 3 && k < tr.length(); k++) node.translation[k] = (float) tr.getDouble(k);
      }
      JSONObject mesh = meshes.getJSONObject(n.getInt("mesh"));
      JSONArray prims = mesh.getJSONArray("primitives");
      for (int p = 0; p < prims.length(); p++) {
        JSONObject prim = prims.getJSONObject(p);
        Primitive out = new Primitive();
        JSONObject attrs = prim.getJSONObject("attributes");
        out.positions = readVec3(accessors.getJSONObject(attrs.getInt("POSITION")), views, bin);
        if (attrs.has("NORMAL")) {
          out.normals = readVec3(accessors.getJSONObject(attrs.getInt("NORMAL")), views, bin);
        } else {
          out.normals = zeros(out.positions.capacity() / 3);
        }
        if (prim.has("indices")) {
          out.indices = readIndices(accessors.getJSONObject(prim.getInt("indices")), views, bin);
        } else {
          int count = out.positions.capacity() / 3;
          out.indices = IntBuffer.allocate(count);
          for (int k = 0; k < count; k++) out.indices.put(k);
          out.indices.flip();
        }
        out.indexCount = out.indices.capacity();
        if (prim.has("material") && materials != null) {
          JSONObject mat = materials.getJSONObject(prim.getInt("material"));
          JSONObject pbr = mat.optJSONObject("pbrMetallicRoughness");
          if (pbr != null) {
            JSONArray bc = pbr.optJSONArray("baseColorFactor");
            if (bc != null) {
              for (int k = 0; k < 4 && k < bc.length(); k++) out.color[k] = (float) bc.getDouble(k);
            }
            out.metallic = (float) pbr.optDouble("metallicFactor", 0.3);
            out.roughness = (float) pbr.optDouble("roughnessFactor", 0.6);
          }
        }
        g.triangles += out.indexCount / 3;
        node.primitives.add(out);
      }
      g.nodes.add(node);
    }
    Log.i("ATLAS", "glTF " + path + " · nodes " + g.nodes.size() + " · triangles " + g.triangles);
    return g;
  }

  private static FloatBuffer readVec3(JSONObject acc, JSONArray views, ByteBuffer bin) throws Exception {
    JSONObject view = views.getJSONObject(acc.getInt("bufferView"));
    int base = view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0);
    int count = acc.getInt("count");
    int stride = view.optInt("byteStride", 12);
    if (acc.optInt("componentType", 0) != 5126 || !"VEC3".equals(acc.optString("type", ""))) {
      throw new IOException("only float VEC3 attributes are supported");
    }
    FloatBuffer out = FloatBuffer.allocate(count * 3);
    for (int i = 0; i < count; i++) {
      int o = base + i * stride;
      out.put(bin.getFloat(o));
      out.put(bin.getFloat(o + 4));
      out.put(bin.getFloat(o + 8));
    }
    out.flip();
    return out;
  }

  private static IntBuffer readIndices(JSONObject acc, JSONArray views, ByteBuffer bin) throws Exception {
    JSONObject view = views.getJSONObject(acc.getInt("bufferView"));
    int base = view.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0);
    int count = acc.getInt("count");
    int component = acc.optInt("componentType", 0);
    int stride = view.optInt("byteStride", component == 5125 ? 4 : 2);
    IntBuffer out = IntBuffer.allocate(count);
    for (int i = 0; i < count; i++) {
      int o = base + i * stride;
      if (component == 5125) out.put(bin.getInt(o));
      else if (component == 5123) out.put(bin.getShort(o) & 0xffff);
      else if (component == 5121) out.put(bin.get(o) & 0xff);
      else throw new IOException("unsupported index type " + component);
    }
    out.flip();
    return out;
  }

  private static FloatBuffer zeros(int count) {
    return FloatBuffer.allocate(count * 3);
  }

  private static byte[] readAll(InputStream in) throws IOException {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      return out.toByteArray();
    } finally {
      in.close();
    }
  }
}
