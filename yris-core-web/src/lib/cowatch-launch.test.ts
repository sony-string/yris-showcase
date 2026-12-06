import { describe, expect, it } from 'vitest'
import {
  COWATCH_API_BASE_URL,
  COWATCH_EXTENSION_ID,
  isCowatchEnabled,
} from '@/lib/cowatch-launch'

/**
 * 테스트 모드의 빌드 상수 — 프로세스 환경에 배포용 값이 있어도 테스트는 고정값을 써야 한다.
 *
 * 환경 값이 섞이지 않는지는 `VITE_COWATCH_API_BASE_URL=… npx vitest run 이 파일`로 확인한다.
 * 이 파일 자체는 환경을 바꿀 수 없어(설정이 먼저 읽힌다) 고정값만 단언한다.
 */
describe('cowatch-launch', () => {
  it('테스트 모드의 cowatch 주소는 core와 다른 로컬 오리진이다', () => {
    expect(COWATCH_API_BASE_URL).toBe('http://localhost:3001')
  })

  it('테스트 모드의 확장 ID는 고정 테스트 ID다', () => {
    // vite.config.ts의 FIXED_TEST_COWATCH_EXTENSION_ID와 같은 값이다.
    expect(COWATCH_EXTENSION_ID).toBe('abcdefghijklmnopabcdefghijklmnop')
  })

  it('테스트 모드에서는 공개 스위치가 켜져 있다', () => {
    expect(isCowatchEnabled()).toBe(true)
  })
})
