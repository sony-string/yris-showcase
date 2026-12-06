import { setupServer } from 'msw/node'

/** 확장 테스트의 넷플릭스 — 처리기는 테스트마다 `FakeNetflix`가 건다. */
export const netflixServer = setupServer()
