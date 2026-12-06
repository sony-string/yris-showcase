import { describe, expect, it } from 'vitest'
import type { PlotBasisEpisode, RegistrationPrefill } from '@/schemas/anime'
import {
  emptyFormValues,
  fieldForSlug,
  toFormValues,
  toRequestBody,
  validate,
} from './registration-form-state'

/**
 * 자막 보충·회차 지정의 폼 상태 (SPEC-FDH-135-plot-basis-ui §2 지정 값 정규화·저장 · §3).
 *
 * 규칙만 따로 고정한다 — 정규화가 어긋나면 열기만 해도 «변경됨»이 되거나, 칸 하나를 자동으로 돌릴 때
 * 「N화 이후」를 쪼개야 하는 상태가 화면에 남는다.
 */

const PREFILL: RegistrationPrefill = {
  wikiEntrypoint: 'onepiece.fandom.com',
  anilistMediaIds: [{ season: 1, mediaId: 21 }],
  tmdbSeriesId: 37854,
  blockSelection: ['episode-summary'],
  musicSource: 'wiki_catalog',
  sourceToggles: { subs: true, anilistImage: true },
}

function episodes(last: number, decidedThrough: number): PlotBasisEpisode[] {
  return Array.from({ length: last }, (_, index) => {
    const episodeOrdinal = index + 1
    return episodeOrdinal <= decidedThrough
      ? {
          episodeOrdinal,
          state: 'wiki',
          reason: 'wiki_plot_sufficient',
          wikiEnglishChars: 2000,
        }
      : {
          episodeOrdinal,
          state: 'pending',
          reason: null,
          wikiEnglishChars: null,
        }
  })
}

describe('emptyFormValues', () => {
  it('등록 화면은 자막 보충 꺼짐 · 지정 없음에서 시작한다', () => {
    const values = emptyFormValues()

    expect(values.useSubtitle).toBe(false)
    expect(values.subtitleBasis).toStrictEqual({
      ordinals: [],
      fromOrdinal: null,
    })
  })
})

describe('toFormValues — 자막 보충', () => {
  it('두 필드가 없는 응답은 꺼짐 · 지정 없음으로 읽는다', () => {
    const values = toFormValues(PREFILL, [])

    expect(values.useSubtitle).toBe(false)
    expect(values.subtitleBasis).toStrictEqual({
      ordinals: [],
      fromOrdinal: null,
    })
  })

  /** 케이스 11 — 저장 뒤 목록에 새 회차가 생기면 「N화 이후」가 목록 안으로 들어온다. */
  it('목록 안으로 들어온 「N화 이후」를 수집 전 회차 지정으로 옮기고 끝 줄을 마지막 회차 다음으로 민다', () => {
    const values = toFormValues(
      {
        ...PREFILL,
        useSubtitle: true,
        subtitleBasis: { ordinals: [96], fromOrdinal: 101 },
      },
      episodes(120, 94),
    )

    expect(values.subtitleBasis.ordinals).toStrictEqual([
      96,
      ...Array.from({ length: 20 }, (_, index) => 101 + index),
    ])
    expect(values.subtitleBasis.fromOrdinal).toBe(121)
  })

  it('옮길 때 이미 원천이 정해진 회차는 지정에 넣지 않는다', () => {
    const values = toFormValues(
      {
        ...PREFILL,
        useSubtitle: true,
        subtitleBasis: { ordinals: [], fromOrdinal: 9 },
      },
      episodes(12, 10),
    )

    expect(values.subtitleBasis).toStrictEqual({
      ordinals: [11, 12],
      fromOrdinal: 13,
    })
  })

  it('「N화 이후」가 목록 밖이거나 없으면 그대로 둔다', () => {
    const outside = toFormValues(
      {
        ...PREFILL,
        subtitleBasis: { ordinals: [], fromOrdinal: 121 },
      },
      episodes(120, 94),
    )
    const none = toFormValues(
      {
        ...PREFILL,
        subtitleBasis: { ordinals: [101], fromOrdinal: null },
      },
      episodes(120, 94),
    )

    expect(outside.subtitleBasis).toStrictEqual({
      ordinals: [],
      fromOrdinal: 121,
    })
    expect(none.subtitleBasis).toStrictEqual({
      ordinals: [101],
      fromOrdinal: null,
    })
  })

  it('지정 회차를 오름차순 · 중복 없이 둔다', () => {
    const values = toFormValues(
      {
        ...PREFILL,
        subtitleBasis: { ordinals: [106, 101, 101], fromOrdinal: null },
      },
      [],
    )

    expect(values.subtitleBasis.ordinals).toStrictEqual([101, 106])
  })
})

describe('toRequestBody — 자막 보충', () => {
  it('자막 보충과 회차 지정을 늘 싣는다', () => {
    const body = toRequestBody({
      ...emptyFormValues(),
      useSubtitle: true,
      subtitleBasis: { ordinals: [101, 102], fromOrdinal: 121 },
    })

    expect(body.useSubtitle).toBe(true)
    expect(body.subtitleBasis).toStrictEqual({
      ordinals: [101, 102],
      fromOrdinal: 121,
    })
  })
})

describe('validate — 자막 보충', () => {
  /** 케이스 3 */
  it('자막 보충이 켜진 채 자막 수집이 꺼지면 자막 보충 항목에 사유를 붙인다', () => {
    const errors = validate({
      ...emptyFormValues(),
      useSubtitle: true,
      sourceToggles: { subs: false, anilistImage: true },
    })

    expect(errors.useSubtitle).toBe(
      '자막으로 줄거리를 만들려면 자막 수집을 켜야 합니다.',
    )
  })

  it('자막 보충이 꺼져 있으면 자막 수집을 꺼도 걸리지 않는다', () => {
    const errors = validate({
      ...emptyFormValues(),
      useSubtitle: false,
      sourceToggles: { subs: false, anilistImage: true },
    })

    expect(errors.useSubtitle).toBeUndefined()
  })
})

describe('fieldForSlug — 자막 보충', () => {
  /** 케이스 4 */
  it('서버 슬러그를 자막 보충 · 회차 지정 항목으로 옮긴다', () => {
    expect(fieldForSlug('subtitle-basis-requires-subs', null)).toBe(
      'useSubtitle',
    )
    expect(fieldForSlug('invalid-subtitle-basis', null)).toBe('subtitleBasis')
  })
})
