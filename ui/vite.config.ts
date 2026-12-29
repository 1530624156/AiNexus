import { defineConfig } from 'vite'
import type { Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import { createReadStream, statSync } from 'node:fs'
import { resolve } from 'node:path'
import type { IncomingMessage, ServerResponse } from 'node:http'

function annualReportVideoPlugin(): Plugin {
  return {
    name: 'ainexus-annual-report-video',
    configureServer(server) {
      server.middlewares.use((request: IncomingMessage, response: ServerResponse, next) => {
        const pathname = new URL(request.url ?? '/', 'http://vite.local').pathname
        if (pathname !== '/AiNexus-2026.mp4') return next()
        const configuredPath = process.env.VITE_LOCAL_ANNUAL_VIDEO_FILE
        if (!configuredPath) return next()
        const annualReportVideoPath = resolve(configuredPath)
        if (request.method !== 'GET' && request.method !== 'HEAD') {
          response.statusCode = 405
          response.setHeader('Allow', 'GET, HEAD')
          response.end()
          return
        }

        let size: number
        try {
          size = statSync(annualReportVideoPath).size
        } catch {
          response.statusCode = 404
          response.end('Annual report video not found')
          return
        }
        response.setHeader('Content-Type', 'video/mp4')
        response.setHeader('Accept-Ranges', 'bytes')

        const range = request.headers.range
        let start = 0
        let end = size - 1
        if (range) {
          const match = /^bytes=(\d*)-(\d*)$/.exec(range.trim())
          if (!match || size === 0 || (!match[1] && !match[2])) {
            response.statusCode = 416
            response.setHeader('Content-Range', `bytes */${size}`)
            response.end()
            return
          }
          if (match[1]) {
            start = Number(match[1])
            end = match[2] ? Number(match[2]) : size - 1
          } else {
            const suffixLength = Number(match[2])
            start = Math.max(0, size - suffixLength)
            end = size - 1
          }
          if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || end < start || start >= size) {
            response.statusCode = 416
            response.setHeader('Content-Range', `bytes */${size}`)
            response.end()
            return
          }
          end = Math.min(end, size - 1)
          response.statusCode = 206
          response.setHeader('Content-Range', `bytes ${start}-${end}/${size}`)
        }

        const length = end - start + 1
        response.setHeader('Content-Length', String(length))
        if (request.method === 'HEAD') {
          response.end()
          return
        }
        const stream = createReadStream(annualReportVideoPath, { start, end })
        const closeStream = () => stream.destroy()
        request.once('aborted', closeStream)
        response.once('close', () => {
          if (!response.writableEnded) closeStream()
        })
        stream.once('error', error => {
          request.off('aborted', closeStream)
          if (!response.headersSent) next(error)
          else response.destroy(error)
        })
        stream.pipe(response)
      })
    },
  }
}

export default defineConfig({
  plugins: [vue(), annualReportVideoPlugin()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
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
