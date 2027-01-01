import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// tauri expects a fixed dev port and leaves the console to the rust side
export default defineConfig({
  plugins: [react()],
  clearScreen: false,
  server: {
    port: 1420,
    strictPort: true,
    watch: { ignored: ["**/src-tauri/**", "**/core/**"] },
  },
  build: {
    target: "es2021",
    sourcemap: true,
  },
});
