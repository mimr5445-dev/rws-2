import type { NextConfig } from "next";
const config: NextConfig = {
  // Dev-only: allow the sandbox preview host (https://<port>-<id>.e2b.app) and
  // local origins to call the dev server without Next blocking cross-site requests.
  allowedDevOrigins: ["*.e2b.app", "*.arena.ai", "localhost", "127.0.0.1"],
  async headers() {
    return [
      {
        source: "/releases/:file*.apk",
        headers: [
          {
            key: "Content-Type",
            value: "application/vnd.android.package-archive",
          },
          { key: "Content-Disposition", value: "attachment" },
        ],
      },
      {
        source: "/releases/:file*.zip",
        headers: [
          { key: "Content-Type", value: "application/zip" },
          { key: "Content-Disposition", value: "attachment" },
        ],
      },
    ];
  },
};
export default config;
