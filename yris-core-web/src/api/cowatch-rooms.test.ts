import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import { shouldRetryCowatchQuery } from '@/api/cowatch-rooms'
import { ApiError } from '@/lib/api-client'

function apiError(status: number, type: string): ApiError {
  return new ApiError({ type, title: type, status }, status)
}

describe('shouldRetryCowatchQuery', () => {
  it('400 invalid-request는 재시도하지 않는다', () => {
    expect(shouldRetryCowatchQuery(0, apiError(400, 'invalid-request'))).toBe(
      false,
    )
  })

  it('404 같은 다른 4xx도 재시도하지 않는다', () => {
    expect(shouldRetryCowatchQuery(0, apiError(404, 'room-not-found'))).toBe(
      false,
    )
  })

  it('500은 1회만 재시도한다', () => {
    const error = apiError(500, 'about:blank')

    expect(shouldRetryCowatchQuery(0, error)).toBe(true)
    expect(shouldRetryCowatchQuery(1, error)).toBe(false)
  })

  it('응답이 없는 네트워크 오류는 1회 재시도한다', () => {
    expect(shouldRetryCowatchQuery(0, apiError(0, 'network-error'))).toBe(true)
  })

  it('응답 모양이 계약과 다르면 재시도하지 않는다', () => {
    const parseFailure = z.object({ items: z.array(z.string()) }).safeParse({})
    if (parseFailure.success) throw new Error('파싱이 실패해야 하는 입력이다')

    expect(shouldRetryCowatchQuery(0, parseFailure.error)).toBe(false)
  })
})
