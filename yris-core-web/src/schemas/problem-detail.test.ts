import { describe, expect, it } from 'vitest'
import { problemDetailSchema } from '@/schemas/problem-detail'

/**
 * 케이스 40 중 오류 봉투 몫 — 이 스키마만 strict가 아닌 이유를 테스트로 고정한다(§3.6).
 *
 * 2026-07-22 실서버 통합에서 실제로 났던 실패다: 봉투에 strict를 걸어 뒀는데 서버가 RFC 표준
 * 멤버 `instance`를 실어 보내자 parse가 깨졌고, 그 순간 **원래 오류의 `type`을 잃어** §3.4
 * 분기가 전부 '일시 오류'로 뭉개졌다. 그래서 "여분 필드를 통과시킨다"가 여기서는 버그가 아니라
 * 계약이다.
 */
describe('problemDetailSchema', () => {
  it('필수 필드만 있는 최소 봉투를 통과시킨다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'unauthenticated',
      status: 401,
    })

    expect(parsed).toStrictEqual({ type: 'unauthenticated', status: 401 })
  })

  it('RFC 표준 멤버 instance가 실려 와도 파싱이 깨지지 않는다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'reconsent-required',
      title: 'Reconsent required',
      status: 403,
      detail: '재동의가 필요합니다.',
      instance: '/auth/refresh',
    })

    expect(parsed.type).toBe('reconsent-required')
    expect(parsed.instance).toBe('/auth/refresh')
  })

  it('앞으로 늘어날 확장 멤버를 만나도 type을 잃지 않는다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'consent-incomplete',
      status: 422,
      // 서버가 나중에 추가할 수 있는 미지의 확장 — 이것 때문에 분기가 망가지면 안 된다.
      traceId: 'abc-123',
    })

    expect(parsed.type).toBe('consent-incomplete')
  })

  it('pendingPolicies는 서버 필드명 그대로 slug·latestVersion으로 읽는다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'reconsent-required',
      status: 403,
      pendingPolicies: [{ slug: 'privacy-policy', latestVersion: 3 }],
    })

    // 요청 본문의 `{policySlug, version}`과 필드명이 다르다 — 섞으면 재동의 항목이 빈다(§3.6).
    expect(parsed.pendingPolicies).toStrictEqual([
      { slug: 'privacy-policy', latestVersion: 3 },
    ])
  })

  it('type이 없거나 status가 숫자가 아니면 실패한다', () => {
    expect(problemDetailSchema.safeParse({ status: 500 }).success).toBe(false)
    expect(
      problemDetailSchema.safeParse({ type: 'x', status: '500' }).success,
    ).toBe(false)
  })

  it('모르는 정책 슬러그가 담긴 pendingPolicies는 실패한다', () => {
    const result = problemDetailSchema.safeParse({
      type: 'reconsent-required',
      status: 403,
      pendingPolicies: [{ slug: 'marketing', latestVersion: 1 }],
    })

    expect(result.success).toBe(false)
  })

  it('한도 소진 429의 확장 필드 resetsAt을 싣는다(SPEC-FDH-112-web §3.2)', () => {
    const parsed = problemDetailSchema.parse({
      type: 'recall-quota-exhausted',
      status: 429,
      instance: '/v1/episode-recall/chats/x/messages',
      resetsAt: '2026-09-27T10:00:00Z',
    })

    expect(parsed.resetsAt).toBe('2026-09-27T10:00:00Z')
  })

  it('닉네임 변경 쿨다운 429의 확장 필드 nextChangeAt을 싣는다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'nickname-change-cooldown',
      status: 429,
      instance: '/v1/users/me/profile',
      nextChangeAt: '2026-10-18T03:00:00Z',
    })

    expect(parsed.nextChangeAt).toBe('2026-10-18T03:00:00Z')
  })

  it('nextChangeAt 형식이 깨졌으면 그 값만 버리고 type은 남긴다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'nickname-change-cooldown',
      status: 429,
      nextChangeAt: '곧',
    })

    expect(parsed.type).toBe('nickname-change-cooldown')
    expect(parsed.nextChangeAt).toBeUndefined()
  })

  it('닉네임 시도 한도 429의 확장 필드 nextAttemptAt을 그대로 싣는다', () => {
    const parsed = problemDetailSchema.parse({
      type: 'nickname-attempts-exceeded',
      status: 429,
      instance: '/v1/users/me/profile',
      nextAttemptAt: '2026-10-22T06:00:00Z',
    })

    expect(parsed.nextAttemptAt).toBe('2026-10-22T06:00:00Z')
  })

  it('nextAttemptAt이 깨졌거나 오프셋이 붙었거나 숫자면 그 값만 버리고 type은 남긴다', () => {
    for (const nextAttemptAt of [
      '곧',
      '2026-10-22T15:00:00+09:00',
      1761112800000,
    ]) {
      const parsed = problemDetailSchema.parse({
        type: 'nickname-attempts-exceeded',
        status: 429,
        nextAttemptAt,
      })

      expect(parsed.type).toBe('nickname-attempts-exceeded')
      expect(parsed.nextAttemptAt).toBeUndefined()
    }
  })
})
