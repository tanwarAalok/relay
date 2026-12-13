import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";

// The app lives under /app/. In development (npm run dev) it calls the API through /api, which
// this server proxies to the Spring app on :8080. The production build is served by Spring itself
// (Gradle copies it to static/app/), on the same origin as the API, so it calls the API paths directly.
export default defineConfig({
  base: "/app/",
  plugins: [react(), tailwindcss()],
  server: {
    proxy: {
      "/api": { target: "http://localhost:8080", rewrite: (path) => path.replace(/^\/api/, "") },
    },
  },
  build: { outDir: "../build/frontend", emptyOutDir: true },
  test: { environment: "node" },
});
