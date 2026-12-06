/// <reference types="vitest/config" />
import { defineConfig } from 'vitest/config'
import { WxtVitest } from 'wxt/testing/vitest-plugin'

/**
 * 단위 테스트 — Vitest(jsdom) + WXT `fakeBrowser` + MSW(SPEC-FDH-234-ext-shell §4).
 *
 * `WxtVitest()`가 `wxt/browser`를 `fakeBrowser`로 바꾸고 `@/` 별칭을 건다. fakeBrowser에 없는
 * 크롬 API(`cookies`·`sidePanel`·`i18n.getUILanguage`·포트)는 `src/test/fake-chrome.ts`가 채운다.
 */
export default defineConfig({
  plugins: [WxtVitest()],
  test: {
    globals: false,
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.{test,spec}.{ts,tsx}'],
    exclude: ['e2e/**', 'node_modules/**'],
    // 테스트 모드는 `.env.<모드>` 파일이 없어 개발값을 그대로 준다 — MSW는 주소의 경로로만 가른다.
    env: {
      VITE_API_BASE_URL: 'http://localhost:8080',
      VITE_COWATCH_API_BASE_URL: 'http://localhost:8082',
      VITE_WEB_BASE_URL: 'http://localhost:5173',
      VITE_SHARE_BASE_URL: 'http://localhost:5173',
      VITE_PROFILE_MENU_ENABLED: 'false',
    },
  },
})
