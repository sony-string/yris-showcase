import { describe, expect, it } from 'vitest'
import { problemDetailSchema } from '@/schemas/problem-detail'

describe('problemDetailSchema', () => {
  it('비번방 시도 초과 응답의 retryAfterMs를 파싱 뒤에도 남긴다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'join-attempts-exceeded',
      title: 'Too Many Requests',
      status: 429,
      retryAfterMs: 5000,
    })

    expect(parsed.retryAfterMs).toBe(5000)
  })
})
