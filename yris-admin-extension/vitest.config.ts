import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vitest/config'

/**
 * 단위 테스트 (SPEC-FDH-230-ext §4). 서비스 워커 코드는 DOM이 없으므로 node 환경이고, 팝업 테스트만
 * 파일 머리의 `@vitest-environment jsdom`으로 jsdom에서 돈다. 넷플릭스는 MSW(node)가 받는다.
 */
export default defineConfig({
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts', 'scripts/**/*.test.ts'],
    setupFiles: ['./src/test/setup.ts'],
  },
})
