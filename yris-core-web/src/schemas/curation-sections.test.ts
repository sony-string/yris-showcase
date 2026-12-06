import { describe, expect, it } from 'vitest'
import { curationSectionItemsSchema } from '@/schemas/curation-sections'

/**
 * 섹션별 카드 응답 계약 스키마.
 *
 * required 3(`animeId`·`title`·`coverAssetUrl`) / nullable 3(`genreCode`·`totalEpisodes`·
 * `recommendationReason`) 이분이 전부다. 항목에는 **정렬 키 필드가 없다** — "`CurationItem`에는
 * 순서 필드를 두지 않는다(FE가 쓰지 않는 정렬 키는 소비자 0인 필드다)".
 */

/** 계약을 만족하는 카드 한 장. nullable 3개도 채워 둔 상태가 기본형이고, 케이스가 한 필드씩 흔든다. */
function validItem(overrides: Record<string, unknown> = {}) {
  return {
    animeId: 101,
    title: '별의 항해자',
    coverAssetUrl: 'https://cdn.yris.test/covers/101.jpg',
    genreCode: 'action',
    totalEpisodes: 24,
    recommendationReason: '1화부터 세계관이 열린다',
    hasViewableGuide: true,
    ...overrides,
  }
}

/**
 * required 누락 케이스의 입력.
 *
 * 구조분해로 버리면 미사용 변수가 되어 린트에 걸리고, `delete`는 동적 키 삭제 금지 룰에 걸린다 —
 * 남은 방법이 필터링이다.
 */
function omit(source: Record<string, unknown>, key: string) {
  return Object.fromEntries(
    Object.entries(source).filter(([name]) => name !== key),
  )
}

describe('curationSectionItemsSchema', () => {
  // 이 값을 싣기 전 서버의 응답도 받아야 한다 — 필드가 없으면 볼 수 있는 쪽(true)으로 둔다.
  it('hasViewableGuide가 없는 카드는 true로 받는다', () => {
    const parsed = curationSectionItemsSchema.parse({
      items: [omit(validItem(), 'hasViewableGuide')],
    })

    expect(parsed.items[0].hasViewableGuide).toBe(true)
  })

  // 성공 기준선 — 아래 throw 케이스들이 "무조건 throw하는 스키마"로 통과하지 못하게 한다.
  it('카드 목록 응답을 파싱한다', () => {
    const parsed = curationSectionItemsSchema.parse({ items: [validItem()] })

    expect(parsed.items).toStrictEqual([validItem()])
  })

  // 미저작·미보유가 정상 값이다 — "nullable 필드 일부가 누락되면 그 필드만 생략하고
  // 카드(제목·커버·'가이드 보기')는 정상 렌더한다." `.optional()`로 쓰면 null이 throw가 된다.
  it('nullable 3개가 모두 null이어도 파싱한다', () => {
    const degraded = validItem({
      genreCode: null,
      totalEpisodes: null,
      recommendationReason: null,
    })

    const parsed = curationSectionItemsSchema.parse({ items: [degraded] })

    expect(parsed.items[0]).toStrictEqual(degraded)
  })

  // 항목 0건 게시 섹션이 서버에서 `items: []`로 오는 것이 정상 경로다
  // ("게시 섹션 자체는 항목이 0건이 되더라도 `items: []`로 응답에 남는다").
  // 여기서 throw하면 그 섹션이 오류 상태로 떨어진다.
  it('카드가 하나도 없는 응답을 파싱한다', () => {
    const parsed = curationSectionItemsSchema.parse({ items: [] })

    expect(parsed.items).toStrictEqual([])
  })

  // animeId는 FDH-100(회차 선택 모달)이 이어받을 유일한 키다 — 없으면 CTA가 갈 곳이 없다.
  it('animeId가 없으면 throw 한다', () => {
    expect(() =>
      curationSectionItemsSchema.parse({
        items: [omit(validItem(), 'animeId')],
      }),
    ).toThrow()
  })

  // 제목은 카드의 본문이자 커버 `alt`다 — 없으면 접근성까지 함께 무너진다.
  it('title이 없으면 throw 한다', () => {
    expect(() =>
      curationSectionItemsSchema.parse({ items: [omit(validItem(), 'title')] }),
    ).toThrow()
  })

  // 커버 없이 게시된 작품은 정상 값이다 — 카드 한 장이 섹션 전체를 하드 실패시키면 안 된다.
  it('coverAssetUrl이 null이어도 파싱한다', () => {
    const parsed = curationSectionItemsSchema.parse({
      items: [validItem({ coverAssetUrl: null })],
    })

    expect(parsed.items[0].coverAssetUrl).toBeNull()
  })

  // 값은 null일 수 있어도 키는 항상 온다. optional로 흡수하면 "커버 없음(null)"과
  // "계약 위반(필드 부재)"의 구분이 사라진다.
  it('coverAssetUrl이 없으면 throw 한다', () => {
    expect(() =>
      curationSectionItemsSchema.parse({
        items: [omit(validItem(), 'coverAssetUrl')],
      }),
    ).toThrow()
  })

  // 빈 배열과 필드 부재를 구분한다 — 전자는 정상, 후자는 계약 위반이다.
  it('items 필드 자체가 없으면 throw 한다', () => {
    expect(() => curationSectionItemsSchema.parse({})).toThrow()
  })

  // 총 화수는 "모름(null)"이거나 1 이상이다. 0을 허용하면 화면에 '총 0화'가 뜬다 —
  // 모름과 0은 다른 상태이므로 모름은 null 쪽으로만 흡수한다.
  it('totalEpisodes가 0 이하이면 throw 한다', () => {
    expect(() =>
      curationSectionItemsSchema.parse({
        items: [validItem({ totalEpisodes: 0 })],
      }),
    ).toThrow()
  })

  // 판별자·정렬 키·게시 상태는 이 계약에 없다. 서버가 실수로 내려도 FE가 그것으로
  // 분기하는 코드가 자라날 수 없게, 파싱 단계에서 잘라 낸다.
  it('계약에 없는 필드는 파싱 결과에 실리지 않는다', () => {
    const parsed = curationSectionItemsSchema.parse({
      items: [
        validItem({
          displayOrder: 3,
          cardType: 'wide',
          publishStatus: 'opened',
        }),
      ],
    })

    expect(parsed.items[0]).not.toHaveProperty('displayOrder')
    expect(parsed.items[0]).not.toHaveProperty('cardType')
    expect(parsed.items[0]).not.toHaveProperty('publishStatus')
  })
})
