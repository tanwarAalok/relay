import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Builds one JS file and one CSS file with fixed names. Gradle copies them into the Spring app's
// static/console/builder/, and Spring's content-hash resource versioning busts caches.
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: "../build/frontend",
    emptyOutDir: true,
    rollupOptions: {
      input: "src/main.tsx",
      output: {
        entryFileNames: "builder.js",
        assetFileNames: "builder[extname]",
        inlineDynamicImports: true,
      },
    },
  },
  test: {
    environment: "node",
  },
});
