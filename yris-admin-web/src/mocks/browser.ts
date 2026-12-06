import { setupWorker } from 'msw/browser'
import { addTvingSceneMock } from './cowatch-title-handlers'
import { handlers } from './handlers'

// dev 목에는 TVING 시험 장면(작품 17 「주술회전」)을 더한다 — TVING 탭을 목만으로 끝까지 본다
// (SPEC-FDH-409-admin 케이스 W24). 테스트(Node 서버)의 기본 목록에는 없다.
addTvingSceneMock()

/** 브라우저(개발 모드)에서 네트워크를 가로채는 Service Worker. */
export const worker = setupWorker(...handlers)
