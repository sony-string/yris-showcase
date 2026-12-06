import { describe, expect, it } from 'vitest'
import type { CurationSection } from '@/schemas/curation'
import {
  addItem,
  hasFormError,
  isFormDirty,
  moveItem,
  placeItemAt,
  toPreviewSection,
  toSectionForm,
  toSectionRequest,
  validateSectionForm,
  withServerItemValues,
} from './section-form'
import type { SectionFormItem } from './section-form'

const SECTION: CurationSection = {
  sectionId: 41,
  slug: 'weekly-picks',
  title: { ko: '이번 주 신작 픽', en: 'Weekly Picks' },
  subtitle: { ko: '이번 주에 새로 올라온 작품 중에서', en: null },
  publishedOrder: 1,
  updatedAt: '2026-08-12T19:58:00+09:00',
  items: [
    {
      animeId: 23,
      displayTitle: '스파이 패밀리',
      coverUrl: null,
      genreCode: '코미디',
      totalEpisodes: 37,
      isOpened: true,
      displayOrder: 1,
      recommendationReason: { ko: '입문 추천', en: null },
    },
    {
      animeId: 41,
      displayTitle: '체인소 맨',
      coverUrl: null,
      genreCode: '액션',
      totalEpisodes: 12,
      isOpened: true,
      displayOrder: 2,
      recommendationReason: { ko: null, en: null },
    },
  ],
}

function itemOf(animeId: number): SectionFormItem {
  return {
    animeId,
    displayTitle: `작품 ${animeId}`,
    coverUrl: null,
    genreCode: null,
    totalEpisodes: null,
    isOpened: true,
    reasonKo: '',
    reasonEn: '',
  }
}

describe('toSectionForm', () => {
  it('없는 값은 빈 문자열로 펴서 두 언어 입력을 그대로 연다', () => {
    const form = toSectionForm(SECTION)

    expect(form.subtitleEn).toBe('')
    expect(form.items[1].reasonKo).toBe('')
  })
})

describe('toSectionRequest', () => {
  it('빈 입력은 null로 되돌려 보낸다', () => {
    const form = { ...toSectionForm(SECTION), subtitleKo: '   ' }

    expect(toSectionRequest(form).subtitle).toStrictEqual({
      ko: null,
      en: null,
    })
  })

  it('항목은 배열 순서 그대로 실린다 — 순서 재계산은 서버 몫이다', () => {
    const form = toSectionForm(SECTION)
    const request = toSectionRequest({
      ...form,
      items: moveItem(form.items, 41, 'up'),
    })

    expect(request.items.map((item) => item.animeId)).toStrictEqual([41, 23])
  })
})

describe('toPreviewSection', () => {
  it('저장 전 순서·추천 이유를 실은 섹션으로 되돌린다', () => {
    const form = toSectionForm(SECTION)
    const draft = toPreviewSection(SECTION, {
      ...form,
      items: moveItem(form.items, 41, 'up'),
    })

    expect(draft.items.map((item) => item.animeId)).toStrictEqual([41, 23])
    expect(draft.items.map((item) => item.displayOrder)).toStrictEqual([1, 2])
    expect(draft.items[1].recommendationReason.ko).toBe('입문 추천')
  })

  it('편집 대상이 아닌 작품 축 값은 그대로 남긴다', () => {
    const draft = toPreviewSection(SECTION, toSectionForm(SECTION))

    expect(draft.sectionId).toBe(41)
    expect(draft.publishedOrder).toBe(1)
    expect(draft.items[0].isOpened).toBe(true)
    expect(draft.items[0].genreCode).toBe('코미디')
  })
})

describe('isFormDirty', () => {
  it('값을 하나라도 고치면 저장하지 않은 편집으로 본다', () => {
    const baseline = toSectionForm(SECTION)

    expect(isFormDirty({ ...baseline, titleKo: '다른 제목' }, baseline)).toBe(
      true,
    )
  })

  it('앞뒤 공백만 다르면 같은 값으로 본다', () => {
    const baseline = toSectionForm(SECTION)

    expect(
      isFormDirty({ ...baseline, titleKo: ' 이번 주 신작 픽 ' }, baseline),
    ).toBe(false)
  })
})

describe('validateSectionForm', () => {
  it('제목 한국어가 31자면 상한 오류를 낸다', () => {
    const form = { ...toSectionForm(SECTION), titleKo: '가'.repeat(31) }
    const errors = validateSectionForm(form)

    expect(errors.titleKo).toBe(
      '제목(한국어) 길이 상한을 넘었습니다 — 30자 이내로 줄이세요',
    )
    expect(hasFormError(errors)).toBe(true)
  })

  it('영문 상한은 한글의 두 배라 60자까지 통과시킨다', () => {
    const form = { ...toSectionForm(SECTION), titleEn: 'a'.repeat(60) }

    expect(validateSectionForm(form).titleEn).toBeUndefined()
  })

  it('대문자·밑줄이 섞인 슬러그를 거부한다', () => {
    const form = { ...toSectionForm(SECTION), slug: 'Beginner_Friendly' }

    expect(validateSectionForm(form).slug).toBe(
      '슬러그는 소문자·숫자·하이픈만 쓸 수 있습니다',
    )
  })

  it('추천 이유 한국어가 51자면 그 행에 오류를 붙인다', () => {
    const form = toSectionForm(SECTION)
    const errors = validateSectionForm({
      ...form,
      items: [{ ...form.items[0], reasonKo: '가'.repeat(51) }, form.items[1]],
    })

    expect(errors.items[23]).toBe(
      '추천 이유(한국어) 길이 상한을 넘었습니다 — 50자 이내로 줄이세요',
    )
  })

  it('상한 안쪽 값은 오류가 없다', () => {
    expect(hasFormError(validateSectionForm(toSectionForm(SECTION)))).toBe(
      false,
    )
  })
})

describe('addItem', () => {
  it('같은 작품 재추가를 거부한다', () => {
    const result = addItem([itemOf(23)], {
      animeId: 23,
      displayTitle: '스파이 패밀리',
      isOpened: true,
      coverUrl: null,
    })

    expect(result.error).toBe('이미 이 섹션에 있는 작품입니다')
    expect(result.items).toHaveLength(1)
  })

  it('작품이 20개면 21개째를 거부한다', () => {
    const items = Array.from({ length: 20 }, (_, index) => itemOf(index + 1))

    const result = addItem(items, {
      animeId: 99,
      displayTitle: '하이큐!!',
      isOpened: true,
      coverUrl: null,
    })

    expect(result.error).toBe('한 섹션에 작품은 최대 20개입니다')
    expect(result.items).toHaveLength(20)
  })

  it('검색 결과의 표지를 그대로 들고 들어간다 — 저장 전부터 포스터가 보인다', () => {
    const result = addItem([], {
      animeId: 3,
      displayTitle: '진격의 거인',
      isOpened: true,
      coverUrl: 'https://asset.test/cover/3/cover.a.img',
    })

    expect(result.items[0].coverUrl).toBe(
      'https://asset.test/cover/3/cover.a.img',
    )
  })

  it('새 작품은 목록 말미에 붙고 추천 이유는 비어 있다', () => {
    const result = addItem([itemOf(23)], {
      animeId: 55,
      displayTitle: '봇치 더 록!',
      isOpened: false,
      coverUrl: null,
    })

    expect(result.error).toBeNull()
    expect(result.items[1]).toStrictEqual({
      animeId: 55,
      displayTitle: '봇치 더 록!',
      coverUrl: null,
      genreCode: null,
      totalEpisodes: null,
      isOpened: false,
      reasonKo: '',
      reasonEn: '',
    })
  })
})

describe('moveItem', () => {
  it('행을 한 칸 올린다', () => {
    const items = [itemOf(1), itemOf(2), itemOf(3)]

    expect(moveItem(items, 3, 'up').map((item) => item.animeId)).toStrictEqual([
      1, 3, 2,
    ])
  })

  it('맨 위 행을 더 올려도 그대로다', () => {
    const items = [itemOf(1), itemOf(2)]

    expect(moveItem(items, 1, 'up')).toStrictEqual(items)
  })
})

describe('placeItemAt', () => {
  it('드래그로 놓은 자리에 행을 꽂는다', () => {
    const items = [itemOf(1), itemOf(2), itemOf(3)]

    expect(placeItemAt(items, 1, 2).map((item) => item.animeId)).toStrictEqual([
      2, 3, 1,
    ])
  })
})

describe('withServerItemValues', () => {
  const server: CurationSection = {
    ...SECTION,
    items: SECTION.items.map((item) =>
      item.animeId === 41
        ? { ...item, coverUrl: 'https://asset.test/cover/41/cover.b.img' }
        : item,
    ),
  }

  it('저장 뒤 다시 읽은 작품 축 값으로 표지를 채우고 편집한 값은 그대로 둔다', () => {
    const form = toSectionForm(SECTION)
    const edited = {
      ...form,
      titleKo: '바꾼 제목',
      items: [
        { ...form.items[1], reasonKo: '고친 이유' },
        form.items[0],
        itemOf(77),
      ],
    }

    const merged = withServerItemValues(edited, server)

    expect(merged.titleKo).toBe('바꾼 제목')
    expect(merged.items.map((item) => item.animeId)).toStrictEqual([41, 23, 77])
    expect(merged.items[0]).toStrictEqual({
      ...edited.items[0],
      coverUrl: 'https://asset.test/cover/41/cover.b.img',
    })
    expect(merged.items[2]).toBe(edited.items[2])
    expect(isFormDirty(merged, edited)).toBe(false)
  })

  it('바뀐 값이 없으면 같은 폼을 돌려준다', () => {
    const form = toSectionForm(SECTION)

    expect(withServerItemValues(form, SECTION)).toBe(form)
  })
})
