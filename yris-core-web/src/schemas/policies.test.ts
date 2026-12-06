import { describe, expect, it } from 'vitest'
import { parsePolicySlugs, policyDocumentSchema } from '@/schemas/policies'

/** 케이스 40 중 정책 문서 몫 (§3.6) + `policies` param 파싱(§3.1). */
describe('policyDocumentSchema', () => {
  const valid = {
    slug: 'privacy-policy',
    version: 3,
    publishedAt: '2026-07-01T00:00:00Z',
    lang: 'ko',
    body: '본문',
  }

  it('계약대로 온 응답을 통과시킨다', () => {
    expect(policyDocumentSchema.parse(valid)).toStrictEqual(valid)
  })

  it('1차 Stub이라 본문이 비어 있어도 통과시킨다', () => {
    expect(policyDocumentSchema.parse({ ...valid, body: '' }).body).toBe('')
  })

  it('여분 필드가 있으면 실패한다', () => {
    const result = policyDocumentSchema.safeParse({ ...valid, draft: true })

    expect(result.success).toBe(false)
  })

  it('필수 필드가 빠지면 실패한다', () => {
    // `version`은 동의 제출 본문에 그대로 실리는 값이라 누락이 곧 잘못된 동의 기록이 된다.
    expect(
      policyDocumentSchema.safeParse({
        slug: 'privacy-policy',
        publishedAt: '2026-07-01T00:00:00Z',
        lang: 'ko',
        body: '본문',
      }).success,
    ).toBe(false)
  })

  it('지원하지 않는 슬러그·언어는 실패한다', () => {
    expect(
      policyDocumentSchema.safeParse({ ...valid, slug: 'marketing' }).success,
    ).toBe(false)
    expect(
      policyDocumentSchema.safeParse({ ...valid, lang: 'ja' }).success,
    ).toBe(false)
  })
})

describe('parsePolicySlugs', () => {
  it('콤마 조인 슬러그를 목록으로 읽는다', () => {
    expect(parsePolicySlugs('privacy-policy,terms')).toStrictEqual([
      'privacy-policy',
      'terms',
    ])
  })

  it('공백이 섞여 있어도 읽는다', () => {
    expect(parsePolicySlugs('privacy-policy, terms')).toStrictEqual([
      'privacy-policy',
      'terms',
    ])
  })

  it('모르는 값은 조용히 버리고 아는 것만 남긴다', () => {
    // 주소창에서 사람이 고칠 수 있는 param이라 위조 입력이 정상 경로다 — throw 하면 위조
    // 하나로 재동의 모달 자체가 안 뜬다(§3.1).
    expect(parsePolicySlugs('terms,marketing')).toStrictEqual(['terms'])
  })

  it('중복은 한 번만 남긴다', () => {
    expect(parsePolicySlugs('terms,terms')).toStrictEqual(['terms'])
  })

  it('값이 없으면 빈 목록이다', () => {
    expect(parsePolicySlugs(undefined)).toStrictEqual([])
    expect(parsePolicySlugs('')).toStrictEqual([])
    expect(parsePolicySlugs('marketing')).toStrictEqual([])
  })
})
