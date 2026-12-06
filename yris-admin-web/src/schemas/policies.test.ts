import { describe, expect, it } from 'vitest'
import { policyListSchema, policyVersionSchema } from './policies'

/**
 * 약관·처리방침 계약 — 성공 응답은 strict 다 (SPEC-FDH-289-admin-fe 케이스 45).
 *
 * 화면 쪽 결과(파싱 실패 → 「일시 장애」 문구)는 라우트 케이스 8과 `messages.test.ts`가 본다.
 */

const LIST = {
  policies: [
    {
      slug: 'privacy-policy',
      versions: [
        {
          version: 2,
          status: 'DRAFT',
          publishedAt: null,
          publishedBy: null,
          lastSavedBy: 'admin-example',
          lastSavedAt: '2026-10-07T13:40:00Z',
        },
      ],
    },
    { slug: 'terms', versions: [] },
  ],
}

const VERSION = {
  slug: 'privacy-policy',
  version: 2,
  status: 'DRAFT',
  publishedAt: null,
  bodyKo: '제1조',
  bodyEn: null,
  history: [
    { action: 'CREATE', actorName: 'admin-example', at: '2026-10-07T12:05:00Z' },
  ],
}

describe('케이스 45 · 스키마 strict', () => {
  it('계약대로의 목록·버전 응답은 통과한다', () => {
    expect(policyListSchema.safeParse(LIST).success).toBe(true)
    expect(policyVersionSchema.safeParse(VERSION).success).toBe(true)
  })

  it('목록 버전에 모르는 키가 있으면 실패한다', () => {
    const extra = structuredClone(LIST)
    Object.assign(extra.policies[0].versions[0], { closedAt: null })
    expect(policyListSchema.safeParse(extra).success).toBe(false)
  })

  it('목록 버전에서 lastSavedBy·lastSavedAt이 빠지면 실패한다', () => {
    const missing = structuredClone(LIST)
    const row: Record<string, unknown> = missing.policies[0].versions[0]
    delete row.lastSavedAt
    expect(policyListSchema.safeParse(missing).success).toBe(false)
  })

  it('버전 응답에 모르는 키가 있거나 키가 빠지면 실패한다', () => {
    expect(
      policyVersionSchema.safeParse({ ...VERSION, publishedBy: null }).success,
    ).toBe(false)
    const withoutHistory: Record<string, unknown> = { ...VERSION }
    delete withoutHistory.history
    expect(policyVersionSchema.safeParse(withoutHistory).success).toBe(false)
  })

  it('모르는 상태·동작 값은 실패한다', () => {
    expect(
      policyVersionSchema.safeParse({ ...VERSION, status: 'DELETED' }).success,
    ).toBe(false)
    expect(
      policyVersionSchema.safeParse({
        ...VERSION,
        history: [{ action: 'DELETE', actorName: 'a', at: 'x' }],
      }).success,
    ).toBe(false)
  })
})
