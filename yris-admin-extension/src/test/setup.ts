import { afterAll, afterEach, beforeAll, vi } from 'vitest'
import { netflixServer } from './netflix-server'

// 확장 단위 테스트 준비 — node 환경(SPEC-FDH-230-ext §4). 웹 준비 파일(`src/test/setup.ts`)과 섞지 않는다.
// 넷플릭스는 MSW가 받는다. 처리기가 없는 요청은 실패로 본다 — 실제 넷플릭스를 부르지 않는다.
beforeAll(() => netflixServer.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  netflixServer.resetHandlers()
  vi.useRealTimers()
})
afterAll(() => netflixServer.close())
