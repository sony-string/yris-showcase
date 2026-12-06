import { beforeEach, describe, expect, it } from 'vitest'
import {
  fetchNicknameAiAttemptLimit,
  saveNicknameAiAttemptLimit,
} from '@/api/nickname-ai-attempt-limit'
import { ApiError } from '@/lib/fetch-client'
import { resetNicknameAiAttemptLimitMocks } from '@/mocks/nickname-ai-attempt-limit-handlers'
import { createMockSession, setMockSession } from '@/mocks/session-state'

/**
 * 거절 시도 한도 목이 계약을 지나는가 (SPEC-FDH-327-admin-web 케이스 49).
 *
 * `api/nickname-ai-attempt-limit.ts`가 응답을 strict 스키마로 `parse`하므로, 이 파일이 빨개지는 것은 목이
 * 계약보다 좁거나 넓다는 뜻이다. 목 위에서 도는 화면 테스트가 이 그물에 기댄다.
 */

beforeEach(() => {
  resetNicknameAiAttemptLimitMocks()
  setMockSession(createMockSession('admin-example2'))
})

const BASE = 'http://localhost:3000'

async function rawPut(payload: unknown, contentType = 'application/json') {
  const response = await fetch(`${BASE}/v1/nickname-ai/attempt-limit`, {
    method: 'PUT',
    headers: { 'Content-Type': contentType },
    body: typeof payload === 'string' ? payload : JSON.stringify(payload),
  })
  return { status: response.status, json: await response.json() }
}

function invalid(detail: string) {
  return {
    status: 400,
    json: {
      type: 'invalid-request',
      title: 'invalid-request',
      status: 400,
      detail,
    },
  }
}

const MAX_REJECTIONS = 'maxRejections must be an integer from 1 to 100'
const WINDOW_MINUTES = 'windowMinutes must be an integer from 1 to 1440'

describe('변경', () => {
  it('두 칸을 저장해 둘 다 「설정됨」이 되고, 바꾼 사람은 세션 계정 · 시각은 UTC다', async () => {
    const saved = await saveNicknameAiAttemptLimit({
      maxRejections: 5,
      windowMinutes: 30,
    })

    expect(saved).toMatchObject({
      maxRejections: { value: 5, configured: true },
      windowMinutes: { value: 30, configured: true },
      updatedBy: 'admin-example2',
    })
    expect(saved.updatedAt).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}.*Z$/)
    // 다음 조회가 같은 값을 본다.
    expect(await fetchNicknameAiAttemptLimit()).toEqual(saved)
  })

  it('경계값 1 · 100 · 1440은 받는다', async () => {
    expect(await rawPut({ maxRejections: 1, windowMinutes: 1 })).toMatchObject({
      status: 200,
    })
    expect(
      await rawPut({ maxRejections: 100, windowMinutes: 1440 }),
    ).toMatchObject({ status: 200 })
  })

  it('둘 다 틀리면 검사 순서대로 maxRejections 하나만 400으로 적는다', async () => {
    expect(await rawPut({ maxRejections: 0, windowMinutes: 0 })).toEqual(
      invalid(MAX_REJECTIONS),
    )
  })

  it.each([
    [{ maxRejections: 5.5, windowMinutes: 30 }, MAX_REJECTIONS],
    [{ maxRejections: '5', windowMinutes: 30 }, MAX_REJECTIONS],
    [{ maxRejections: null, windowMinutes: 30 }, MAX_REJECTIONS],
    [{ maxRejections: true, windowMinutes: 30 }, MAX_REJECTIONS],
    [{ maxRejections: 101, windowMinutes: 30 }, MAX_REJECTIONS],
    [{ windowMinutes: 30 }, MAX_REJECTIONS],
    [{ maxRejections: 5, windowMinutes: 1441 }, WINDOW_MINUTES],
    [{ maxRejections: 5, windowMinutes: '30' }, WINDOW_MINUTES],
    [{ maxRejections: 5 }, WINDOW_MINUTES],
  ])(
    '위반 %j는 400 「%s」이고 아무것도 저장하지 않는다',
    async (payload, detail) => {
      expect(await rawPut(payload)).toEqual(invalid(detail))
      expect(await fetchNicknameAiAttemptLimit()).toMatchObject({
        maxRejections: { configured: false },
        updatedAt: null,
      })
    },
  )

  it('JSON이 아닌 본문은 415 invalid-request다', async () => {
    const result = await rawPut('maxRejections=5', 'text/plain')
    expect(result.status).toBe(415)
    expect(result.json).toMatchObject({ type: 'invalid-request' })
  })

  it('400은 ApiError로 올라와 화면이 슬러그로 가를 수 있다', async () => {
    const error = await saveNicknameAiAttemptLimit({
      maxRejections: 0,
      windowMinutes: 60,
    }).then(
      () => null,
      (caught: unknown) => caught,
    )
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 400, type: 'invalid-request' })
  })
})
