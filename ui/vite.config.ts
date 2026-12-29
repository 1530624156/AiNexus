import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
      // Keep the MP4 in Spring Boot's public static directory in development too.
      // Vite forwards the request so there is only one copy of the 55 MB asset.
      '/AiNexus-2026.mp4': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
    },
  },
  build: {
    // Keep generated assets in ui/dist. The source MP4 lives under
    // src/main/resources/static and is never touched by Vite cleanup.
    outDir: 'dist',
    emptyOutDir: true,
    rollupOptions: {
      output: {
        manualChunks: {
          vue: ['vue'],
          'element-plus': ['element-plus', '@element-plus/icons-vue'],
          'console-api': ['./src/api.ts'],
          'annual-report': ['./src/AnnualReport2026.vue'],
          echarts: ['echarts'],
        },
      },
    },
  },
})
