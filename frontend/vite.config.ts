import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: ['@antv/x6', '@antv/x6-vue-shape'].map(name => ({
      find: new RegExp('^' + name + '$'),
      replacement: name + '/es/index.js',
    })),
  },
  test: { server: { deps: { inline: [/@antv/] } } },
  server: {
    host: '127.0.0.1',
    strictPort: true,
    proxy: { '/api': process.env.API_TARGET || 'http://127.0.0.1:8080' },
  },
})


