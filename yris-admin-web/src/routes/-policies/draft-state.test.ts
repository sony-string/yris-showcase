import { describe, expect, it } from 'vitest'
import {
  baselineOf,
  canPublish,
  dirtyLangs,
  emptyLangs,
  isDirty,
  langDot,
  toBodiesInput,
} from './draft-state'

/** 작성 중 편집의 판정 (SPEC-FDH-289-admin-fe §2 · §5 · 케이스 15). */

const SAVED = baselineOf({ bodyKo: '제1조', bodyEn: 'Article 1' })

describe('기준값', () => {
  it('null 본문은 빈 문자열이다', () => {
    expect(baselineOf({ bodyKo: null, bodyEn: 'a' })).toEqual({
      ko: '',
      en: 'a',
    })
  })
})

describe('케이스 15 · 되돌리면 깨끗', () => {
  it('입력 뒤 원래 값으로 되돌리면 dirty가 아니다', () => {
    const typed = { ...SAVED, ko: '제1조 수정' }
    expect(isDirty(SAVED, typed)).toBe(true)
    expect(dirtyLangs(SAVED, typed)).toEqual(['ko'])

    const reverted = { ...typed, ko: '제1조' }
    expect(isDirty(SAVED, reverted)).toBe(false)
    expect(dirtyLangs(SAVED, reverted)).toEqual([])
  })
})

describe('시행 가능 판정', () => {
  it('두 본문이 저장돼 있고 dirty가 아니고 쓰는 중이 아닐 때만 켠다', () => {
    expect(
      canPublish({ baseline: SAVED, edits: SAVED, isWriting: false }),
    ).toBe(true)
    expect(canPublish({ baseline: SAVED, edits: SAVED, isWriting: true })).toBe(
      false,
    )
    expect(
      canPublish({
        baseline: SAVED,
        edits: { ...SAVED, en: '' },
        isWriting: false,
      }),
    ).toBe(false)
  })

  it('저장된 한쪽 본문이 비면 막힌다 — 편집 칸에 채워도 저장 전이면 그대로다', () => {
    const baseline = baselineOf({ bodyKo: '제1조', bodyEn: null })
    expect(emptyLangs(baseline)).toEqual(['en'])
    expect(
      canPublish({
        baseline,
        edits: { ...baseline, en: 'Article 1' },
        isWriting: false,
      }),
    ).toBe(false)
  })

  it('공백만 있는 본문은 비어 있지 않은 값이다(§8)', () => {
    const baseline = baselineOf({ bodyKo: '제1조', bodyEn: '   ' })
    expect(emptyLangs(baseline)).toEqual([])
    expect(canPublish({ baseline, edits: baseline, isWriting: false })).toBe(
      true,
    )
  })
})

describe('언어 점', () => {
  it('저장 안 한 변경(주황)이 빈 본문(빨강)보다 앞선다', () => {
    const baseline = baselineOf({ bodyKo: '제1조', bodyEn: null })
    expect(langDot('en', baseline, baseline)).toBe('empty')
    expect(langDot('en', baseline, { ...baseline, en: 'A' })).toBe('unsaved')
    expect(langDot('ko', baseline, baseline)).toBeNull()
  })
})

describe('저장 요청 본문', () => {
  it('두 언어를 함께 싣고 빈 칸은 빈 문자열 그대로 보낸다', () => {
    expect(toBodiesInput({ ko: '제1조', en: '' })).toEqual({
      bodyKo: '제1조',
      bodyEn: '',
    })
  })
})
