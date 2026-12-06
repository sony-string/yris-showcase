import { describe, expect, it } from 'vitest'
import {
  bodyOf,
  contentOfBanner,
  draftOf,
  slotWarnings,
  textMissingNotice,
  validateDraft,
} from './display'
import type { MainBanner } from '@/schemas/main-banners'

const saved: MainBanner = {
  id: 2,
  kind: 'IMAGE',
  status: 'LIVE',
  pcImageAssetKey: 'main-banner/a/pc.img',
  pcImageUrl: null,
  mobileImageAssetKey: 'main-banner/a/mobile.img',
  mobileImageUrl: null,
  linkUrl: '/anime/1/guide',
  text: {
    ko: { title: '제목', description: null, ctaLabel: null },
    en: { title: null, description: null, ctaLabel: null },
  },
  startsAt: '2026-10-28T15:43:54.934Z',
  endsAt: null,
  placements: [],
}

describe('고치기 본문', () => {
  it('시작 시각을 안 건드리면 보내지 않아 원래 초가 남는다', () => {
    expect(bodyOf(draftOf(saved), false)).not.toHaveProperty('startsAt')
  })

  it('시작 시각을 바꾸면 그 시각을 보낸다', () => {
    const draft = { ...draftOf(saved), startAt: '2026-11-01T09:00' }
    expect(bodyOf(draft, false).startsAt).toBe('2026-11-01T00:00:00.000Z')
  })

  it('사진 주소가 비어도 서버가 준 키가 있으면 PC·모바일 모두 사진 오류가 아니고, 키를 그대로 보낸다', () => {
    const errors = validateDraft(draftOf(saved))
    expect(errors.pcImage).toBeUndefined()
    expect(errors.mobileImage).toBeUndefined()
    expect(bodyOf(draftOf(saved), false)).toMatchObject({
      pcImageAssetKey: 'main-banner/a/pc.img',
      mobileImageAssetKey: 'main-banner/a/mobile.img',
    })
  })

  it('사진이 한 장이라도 없으면 그 칸 오류다', () => {
    const draft = { ...draftOf(saved), mobile: { url: null, key: undefined } }
    expect(validateDraft(draft)).toMatchObject({
      mobileImage: '모바일 사진을 올려 주세요',
    })
    expect(validateDraft(draft).pcImage).toBeUndefined()
  })

  it('문구는 두 언어를 다 보내고, 빈 칸은 null이다', () => {
    expect(bodyOf(draftOf(saved), false).text).toEqual({
      ko: { title: '제목', description: null, ctaLabel: null },
      en: { title: null, description: null, ctaLabel: null },
    })
  })

  it('글자 수 초과는 언어별 칸으로 잡는다', () => {
    const draft = draftOf(saved)
    draft.text.en.ctaLabel = 'x'.repeat(21)
    expect(Object.keys(validateDraft(draft))).toEqual(['en.ctaLabel'])
  })
})

describe('언어 문구 없음 안내', () => {
  it('그 언어 세 칸이 모두 비면 사진만 나간다고 알린다', () => {
    expect(textMissingNotice(saved, 'en')).toBe(
      '영어 문구 없음 · 사진만 나가요',
    )
    expect(textMissingNotice(saved, 'ko')).toBeNull()
  })
})

describe('칸에 넣기 전 확인', () => {
  const slots = [
    { lang: 'ko', device: 'pc' },
    { lang: 'en', device: 'pc' },
    { lang: 'en', device: 'mobile' },
  ] as const

  it('넣을 칸의 기기 사진·언어 문구 중 빈 것을 하나씩 들고, 칸이 여럿이면 해당 칸을 붙인다', () => {
    const content = {
      ...contentOfBanner(saved),
      hasImage: { pc: true, mobile: false },
    }
    expect(slotWarnings(saved, content, [...slots])).toEqual([
      '모바일 사진이 없어요 (영어 모바일 칸)',
      '한국어 설명이 없어요 (한국어 PC 칸)',
      '한국어 CTA 버튼 문구가 없어요 (한국어 PC 칸)',
      '영어 제목이 없어요 (영어 PC · 영어 모바일 칸)',
      '영어 설명이 없어요 (영어 PC · 영어 모바일 칸)',
      '영어 CTA 버튼 문구가 없어요 (영어 PC · 영어 모바일 칸)',
    ])
  })

  it('칸이 하나면 칸 이름을 붙이지 않고, 다 채웠으면 없다', () => {
    expect(slotWarnings(saved, contentOfBanner(saved), [slots[0]])).toEqual([
      '한국어 설명이 없어요',
      '한국어 CTA 버튼 문구가 없어요',
    ])
    const full = { title: 'a', description: 'b', ctaLabel: 'c' }
    const filled = { ...saved, text: { ko: full, en: full } }
    expect(slotWarnings(filled, contentOfBanner(filled), [...slots])).toEqual(
      [],
    )
  })

  it('1위 방은 묻지 않는다', () => {
    const top = { ...saved, kind: 'COWATCH_TOP' as const }
    expect(slotWarnings(top, contentOfBanner(top), [...slots])).toEqual([])
  })
})
