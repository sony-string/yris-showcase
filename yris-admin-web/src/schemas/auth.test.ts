import { describe, expect, it } from 'vitest'
import { adminSessionSchema, problemDetailSchema } from './auth'

/**
 * 인증 스키마 (`testing.md` §4 — 스키마가 곧 API 계약이라 유닛 대상이다).
 *
 * 계약 정본은 ARCH-FDH-133 §5다.
 */

describe('adminSessionSchema', () => {
  it('계정 ID 와 ISO-8601 UTC 만료 시각을 받는다', () => {
    const parsed = adminSessionSchema.parse({
      accountId: 'admin-example',
      expiresAt: '2026-08-16T09:00:00Z',
    })

    expect(parsed).toStrictEqual({
      accountId: 'admin-example',
      expiresAt: '2026-08-16T09:00:00Z',
    })
  })

  it('밀리초가 붙은 UTC 시각도 받는다', () => {
    expect(() =>
      adminSessionSchema.parse({
        accountId: 'admin-example',
        expiresAt: '2026-08-16T09:00:00.123Z',
      }),
    ).not.toThrow()
  })

  it('만료 시각이 UTC 가 아니라 오프셋 표기면 조용히 통과시키지 않고 throw 한다', () => {
    // 계약이 UTC로 못 박혀 있다 — 다른 표기가 오면 표시가 아홉 시간 어긋난 채 도는 대신
    // 여기서 멈춘다.
    expect(() =>
      adminSessionSchema.parse({
        accountId: 'admin-example',
        expiresAt: '2026-08-16T18:00:00+09:00',
      }),
    ).toThrow()
  })

  it('만료 시각이 빠지면 throw 한다', () => {
    expect(() => adminSessionSchema.parse({ accountId: 'admin-example' })).toThrow()
  })
})

describe('problemDetailSchema', () => {
  it('type 슬러그를 읽고 나머지 필드는 통과시킨다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'invalid-credentials',
      title: 'Unauthorized',
      status: 401,
      detail: 'invalid id or password',
    })

    expect(parsed.type).toBe('invalid-credentials')
  })

  it('type 이 없으면 파싱에 실패한다 — 슬러그 없는 실패로 다뤄져 폴백 문구가 나간다', () => {
    expect(problemDetailSchema.safeParse({ status: 500 }).success).toBe(false)
  })
})
