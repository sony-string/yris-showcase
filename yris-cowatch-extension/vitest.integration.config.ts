import { defineConfig } from 'vitest/config'
import { WxtVitest } from 'wxt/testing/vitest-plugin'

/**
 * 로컬 서버 통합 시험(SPEC-FDH-234-ext-connection §4 층 I) — `npm run test:integration`.
 *
 * cowatch-api `stub` 프로필(계약 9-1)이 떠 있어야 한다. 기본 `npm test`·CI에는 들지 않는다. MSW·jsdom 없이
 * Node의 진짜 WebSocket·fetch로 붙는다. 주소는 `COWATCH_STUB_URL`(기본 `http://localhost:18082`), 서버를
 * 내렸다 올리는 케이스는 `COWATCH_API_DIR`(cowatch-api 체크아웃)이 있을 때만 돈다 — README 「통합 시험」.
 */
export default defineConfig({
  plugins: [WxtVitest()],
  test: {
    globals: false,
    environment: 'node',
    include: ['src/**/*.itest.ts'],
    fileParallelism: false,
    testTimeout: 240_000,
    hookTimeout: 240_000,
    env: {
      VITE_API_BASE_URL: 'http://localhost:8080',
      VITE_COWATCH_API_BASE_URL: 'http://localhost:8082',
      VITE_WEB_BASE_URL: 'http://localhost:5173',
      VITE_SHARE_BASE_URL: 'http://localhost:5173',
      VITE_PROFILE_MENU_ENABLED: 'false',
    },
  },
})
