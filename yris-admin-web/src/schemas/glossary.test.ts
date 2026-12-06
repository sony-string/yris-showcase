import { describe, expect, it } from 'vitest'
import { glossaryListSchema, manualTermListSchema } from './glossary'

/**
 * 스키마가 곧 API 계약이다 (SPEC-FDH-140-web §7 체크포인트).
 *
 * 보는 것은 셋이다 — 전 필드가 통과하는가, 비는 값이 `null`로 살아 남는가, **계약이 값을 늘려도
 * 목록이 죽지 않는가**. 마지막이 이 스키마의 존재 이유다: 유래·매칭 단계를 닫힌 열거로 받으면
 * 서버가 값 하나를 더하는 순간 목록 전체가 파싱에서 죽는다.
 */

const FULL_ENTRY = {
  entityId: '21:term:marines',
  animeId: 21,
  surfaceEn: 'Marines',
  displayKo: '마린즈',
  isPerson: false,
  provenance: 'llm-generated',
  matchStage: 'transliteration',
  exposureCount: 24,
  firstAppearanceOrdinal: 2,
  canonConflict: '해군',
  needsReview: true,
  isWithdrawn: false,
  withdrawnAt: null,
  withdrawnBy: null,
  withdrawReason: null,
  supersededDisplayKo: ['해병대'],
  correctionPending: true,
  pendingDisplayKo: '해군',
}

describe('glossaryListSchema', () => {
  it('등재 행의 전 필드를 그대로 통과시킨다', () => {
    const parsed = glossaryListSchema.parse({ items: [FULL_ENTRY] })

    expect(parsed.items[0]).toStrictEqual(FULL_ENTRY)
  })

  it('표기 미확보 행의 표기는 null로 남는다', () => {
    const parsed = glossaryListSchema.parse({
      items: [{ ...FULL_ENTRY, displayKo: null, firstAppearanceOrdinal: null }],
    })

    expect(parsed.items[0].displayKo).toBeNull()
    expect(parsed.items[0].firstAppearanceOrdinal).toBeNull()
  })

  it('화면이 모르는 유래·매칭 단계도 파싱을 통과한다', () => {
    const parsed = glossaryListSchema.parse({
      items: [
        {
          ...FULL_ENTRY,
          provenance: 'future-provenance',
          matchStage: 'future-stage',
        },
      ],
    })

    expect(parsed.items[0].provenance).toBe('future-provenance')
    expect(parsed.items[0].matchStage).toBe('future-stage')
  })

  it('계약이 필드를 더해도 목록이 죽지 않는다', () => {
    const parsed = glossaryListSchema.parse({
      items: [{ ...FULL_ENTRY, futureField: '아직 화면이 모르는 값' }],
    })

    expect(parsed.items).toHaveLength(1)
  })

  it('등재가 0건이면 빈 배열로 파싱된다', () => {
    expect(glossaryListSchema.parse({ items: [] }).items).toStrictEqual([])
  })
})

describe('manualTermListSchema', () => {
  it('수기 사전 행의 전 필드를 그대로 통과시킨다', () => {
    const term = {
      animeId: 21,
      surfaceEn: 'Grand Line',
      surfaceKey: 'grandline',
      displayKo: '위대한 항로',
      actorName: '김민우',
      createdAt: '2026-08-04T12:10:05Z',
      updatedAt: '2026-08-05T00:12:40Z',
      isWithdrawn: false,
      withdrawnAt: null,
      withdrawnBy: null,
      withdrawReason: null,
    }

    expect(
      manualTermListSchema.parse({ items: [term] }).items[0],
    ).toStrictEqual(term)
  })

  it('등록자가 비어 있어도 파싱을 통과한다', () => {
    const parsed = manualTermListSchema.parse({
      items: [
        {
          animeId: 21,
          surfaceEn: 'Grand Line',
          surfaceKey: 'grandline',
          displayKo: '위대한 항로',
          actorName: null,
          createdAt: '2026-08-04T12:10:05Z',
          updatedAt: '2026-08-05T00:12:40Z',
          isWithdrawn: true,
          withdrawnAt: '2026-08-06T02:00:00Z',
          withdrawnBy: '김민우',
          withdrawReason: '공식 표기 미확정',
        },
      ],
    })

    expect(parsed.items[0].actorName).toBeNull()
  })
})
