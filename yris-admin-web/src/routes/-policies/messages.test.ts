import { describe, expect, it } from 'vitest'
import { ZodError } from 'zod'
import { ApiError } from '@/lib/fetch-client'
import {
  POLICY_MESSAGES,
  classifyWriteFailure,
  deleteConfirmTitle,
  emptyBodyDetail,
  emptyBodyTitle,
  objectParticle,
  publishConfirmTitle,
  publishedBannerTitle,
  publishedSubtitle,
} from './messages'

/** 문구 표와 조사 함수 (SPEC-FDH-289-admin-fe §3.4 · 케이스 29). */

describe('케이스 29 · 시행 확인창 조사', () => {
  it.each([
    [1, '개인정보처리방침 v1을 지금 시행할까요?'],
    [3, '개인정보처리방침 v3을 지금 시행할까요?'],
    [10, '개인정보처리방침 v10을 지금 시행할까요?'],
    [2, '개인정보처리방침 v2를 지금 시행할까요?'],
    [9, '개인정보처리방침 v9를 지금 시행할까요?'],
  ])('v%i → %s', (version, title) => {
    expect(publishConfirmTitle('privacy-policy', version)).toBe(title)
  })

  it('끝자리 한자어 읽기로 고른다 — 1·3·6·7·8·0은 을, 2·4·5·9는 를', () => {
    expect([1, 3, 6, 7, 8, 10, 20].map(objectParticle)).toEqual(
      Array(7).fill('을'),
    )
    expect([2, 4, 5, 9, 12, 15].map(objectParticle)).toEqual(
      Array(6).fill('를'),
    )
  })

  it('삭제 확인창·시행 완료 배너도 같은 조사를 쓴다', () => {
    expect(deleteConfirmTitle('terms', 2)).toBe(
      '이용약관 v2(작성 중)를 삭제할까요?',
    )
    expect(publishedBannerTitle('privacy-policy', 3)).toBe(
      '개인정보처리방침 v3을 시행했어요',
    )
  })
})

describe('빈 본문 배너', () => {
  it('비어 있는 언어를 이름으로, 둘 다 비면 「한국어·영어」로 부른다', () => {
    expect(emptyBodyTitle(['en'])).toBe(
      '영어 본문이 비어 있어 시행할 수 없어요',
    )
    expect(emptyBodyTitle(['ko', 'en'])).toBe(
      '한국어·영어 본문이 비어 있어 시행할 수 없어요',
    )
    expect(emptyBodyDetail(['en'])).toBe(
      '한국어·영어 본문이 모두 있어야 「지금 시행」을 누를 수 있어요. 영어 칸을 채우고 저장하세요.',
    )
  })
})

describe('시행본 부제', () => {
  it('시행한 사람이 없고 기록이 0건이면 SQL로 등록된 버전이라 밝힌다', () => {
    const at = new Date(2026, 8, 1, 10, 0).toISOString()
    expect(publishedSubtitle(at, null, 0)).toBe(
      '시행 2026. 9. 1. 10:00 · 시행한 사람 — (SQL로 등록)',
    )
    expect(publishedSubtitle(at, null, 2)).toBe(
      '시행 2026. 9. 1. 10:00 · 시행한 사람 —',
    )
    expect(publishedSubtitle(at, 'admin-example', 4)).toBe(
      '시행 2026. 9. 1. 10:00 · 시행한 사람 admin-example',
    )
  })
})

describe('쓰기 실패 분류', () => {
  it('슬러그로만 가르고, 슬러그를 못 얻은 실패는 일시 장애다', () => {
    expect(
      classifyWriteFailure(new ApiError(409, 'policy-version-published')),
    ).toBe('already-published')
    expect(
      classifyWriteFailure(new ApiError(404, 'policy-version-not-found')),
    ).toBe('gone')
    expect(classifyWriteFailure(new ApiError(409, 'policy-draft-exists'))).toBe(
      'draft-exists',
    )
    expect(
      classifyWriteFailure(new ApiError(409, 'policy-version-conflict')),
    ).toBe('conflict')
    expect(classifyWriteFailure(new ApiError(409, 'policy-body-missing'))).toBe(
      'body-missing',
    )
    expect(classifyWriteFailure(new ApiError(500, null))).toBe('temporary')
    expect(classifyWriteFailure(new TypeError('Failed to fetch'))).toBe(
      'temporary',
    )
    expect(classifyWriteFailure(new ZodError([]))).toBe('temporary')
    expect(POLICY_MESSAGES.temporary).toBe(
      '일시 장애예요. 잠시 후 다시 시도하세요.',
    )
  })
})
