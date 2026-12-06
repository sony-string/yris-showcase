/// <reference types="vitest/config" />
import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { tanstackRouter } from '@tanstack/router-plugin/vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [
    // The TanStack Router plugin must run before the React plugin so it can
    // generate `src/routeTree.gen.ts` from the files in `src/routes/`.
    tanstackRouter({ target: 'react', autoCodeSplitting: true }),
    react(),
    tailwindcss(),
  ],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    // 로컬 백엔드를 같은 오리진으로 보여 준다 — 세션이 httpOnly + Secure 쿠키라
    // 5173에서 8080으로 직접 쏘면 CORS와 쿠키 양쪽을 따로 풀어야 한다.
    // 목을 켠 상태에서는 MSW가 먼저 가로채므로 이 프록시는 놀고 있다.
    proxy: {
      '/v1': {
        target: process.env.API_PROXY_TARGET ?? 'http://localhost:8080',
      },
      '/auth': {
        target: process.env.API_PROXY_TARGET ?? 'http://localhost:8080',
      },
    },
  },
  test: {
    globals: false,
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    css: true,
    include: ['src/**/*.{test,spec}.{ts,tsx}'],
    exclude: ['e2e/**', 'node_modules/**'],
    // 단위 테스트가 보는 빌드타임 값은 여기서 고정한다 — 바깥 환경을 물려받으면 같은 코드가
    // 실행한 자리에 따라 다른 답을 낸다(배포 잡은 잡 레벨 env 로 이 둘을 깔아 둔다).
    //
    // `VITE_API_BASE_URL` 은 MSW 핸들러가 경로로 매칭하므로 상대 `fetch()` 에 오리진을 준다.
    // `VITE_WEB_BASE_URL` 은 비운다 — 이 값이 있고 없고를 가르는 케이스는 각자 스텁한다.
    // `VITE_NETFLIX_EXTENSION_ID` 도 비운다 — 화면이 매니페스트 `key`의 확장 ID로 붙는지 본다.
    env: {
      VITE_API_BASE_URL: 'http://localhost:3000',
      VITE_WEB_BASE_URL: '',
      VITE_NETFLIX_EXTENSION_ID: '',
      // 1위 방 조회는 cowatch-api로 직접 나간다 — 상대 경로는 Node fetch가 받지 않아 오리진을 준다.
      VITE_COWATCH_API_BASE_URL: 'http://localhost:3001',
    },
  },
})
