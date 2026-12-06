import { beforeEach, describe, expect, it } from 'vitest'
import {
  fetchNicknameAiThresholds,
  saveNicknameAiThresholds,
} from '@/api/nickname-ai-thresholds'
import { ApiError } from '@/lib/fetch-client'
import { resetNicknameAiThresholdMocks } from '@/mocks/nickname-ai-threshold-handlers'
import { createMockSession, setMockSession } from '@/mocks/session-state'

/**
 * 닉네임 AI 기준값 목이 계약을 지나는가.
 *
 * `api/nickname-ai-thresholds.ts`가 응답을 strict 스키마로 `parse`하므로, 이 파일이 빨개지는 것은 목이
 * 계약보다 좁거나 넓다는 뜻이다. 목 위에서 도는 화면 테스트 전부가 이 그물에 기댄다.
 */

beforeEach(() => {
  resetNicknameAiThresholdMocks()
  setMockSession(createMockSession('admin-example2'))
})

const BASE = 'http://localhost:3000'

async function rawPut(payload: unknown) {
  const response = await fetch(`${BASE}/v1/nickname-ai/thresholds`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
  return { status: response.status, json: await response.json() }
}

describe('변경', () => {
  it('세 값을 저장해 셋 다 「설정됨」이 되고, 바꾼 사람은 세션 계정 · 시각은 UTC다', async () => {
    const saved = await saveNicknameAiThresholds({
      inappropriate: 0.65,
      political: 0.7,
      impersonation: 0.8,
    })

    expect(saved).toMatchObject({
      inappropriate: { value: 0.65, configured: true },
      political: { value: 0.7, configured: true },
      impersonation: { value: 0.8, configured: true },
      updatedBy: 'admin-example2',
    })
    expect(saved.updatedAt).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}.*Z$/)
    // 다음 조회가 같은 값을 본다.
    expect(await fetchNicknameAiThresholds()).toEqual(saved)
  })

  it.each([
    [
      { inappropriate: 1.5, political: 0.7, impersonation: 0.7 },
      'inappropriate',
    ],
    [{ inappropriate: 0.7, political: -0.1, impersonation: 0.7 }, 'political'],
    [
      { inappropriate: 0.7, political: 0.7, impersonation: 0.655 },
      'impersonation',
    ],
    [{ inappropriate: 0.7, political: 0.7 }, 'impersonation'],
    [
      { inappropriate: '0.7', political: 0.7, impersonation: 0.7 },
      'inappropriate',
    ],
  ])(
    '값 위반 %j는 400 invalid-request이고 어긴 칸 %s를 admin-api 문장으로 적는다',
    async (payload, field) => {
      expect(await rawPut(payload)).toEqual({
        status: 400,
        json: {
          type: 'invalid-request',
          title: 'invalid-request',
          status: 400,
          detail: `${field} must be a number from 0 to 1 with at most 2 decimal places`,
        },
      })
      // 위반은 아무것도 저장하지 않는다.
      expect(await fetchNicknameAiThresholds()).toMatchObject({
        updatedAt: null,
      })
    },
  )

  it('400은 ApiError로 올라와 화면이 상태로 가를 수 있다', async () => {
    const error = await saveNicknameAiThresholds({
      inappropriate: 2,
      political: 0.7,
      impersonation: 0.7,
    }).then(
      () => null,
      (caught: unknown) => caught,
    )
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 400, type: 'invalid-request' })
  })
})
