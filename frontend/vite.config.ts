import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

// 开发环境把 /api 代理到本地后端（8080），SSE 需要关闭缓冲；生产由 Nginx 反向代理
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
      },
    },
  },
  build: {
    // ECharts 与 ant-design-vue 体积较大，提高告警阈值；路由懒加载已自动拆包
    chunkSizeWarningLimit: 2000,
  },
})
