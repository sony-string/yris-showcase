import { describe, expect, it } from 'vitest'
import { mainPageSchema } from '@/schemas/main-page'

/**
 * 부트스트랩 응답 계약 스키마.
 *
 * required/nullable **이분**이 이 계약의 전부다 — "required는 누락 없다 가정(위반 시 FE Zod
 * throw — 단일 실패모드), nullable 4개만 degrade(필드 생략)". 아래 케이스는 그 경계를 양쪽에서
 * 찍는다 — 통과해야 하는 입력과 throw해야 하는 입력을 짝으로 둔다.
 */

/** 계약을 만족하는 섹션 메타 한 건. 케이스마다 한 필드씩만 흔들어 실패 원인이 하나로 좁혀지게 한다. */
function validSection(overrides: Record<string, unknown> = {}) {
  return {
    slug: 'now-trending',
    title: '지금 뜨는 작품',
    sectionSubtitle: '이번 주 가장 많이 읽힌 가이드',
    displayOrder: 0,
    itemCount: 2,
    ...overrides,
  }
}

/** 계약을 만족하는 이어보기 원소 한 건(required 3필드). */
function validRecentGuide(overrides: Record<string, unknown> = {}) {
  return {
    animeId: 101,
    title: '별의 항해자',
    coverAssetUrl: 'https://cdn.yris.test/covers/101.jpg',
    ...overrides,
  }
}

/** 계약을 만족하는 부트스트랩 응답 한 벌. */
function validMainPage(overrides: Record<string, unknown> = {}) {
  return {
    guideSections: [validSection()],
    recentlyViewedGuides: [validRecentGuide()],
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

describe('mainPageSchema', () => {
  // 성공 기준선 — 아래 throw 케이스들이 "무조건 throw하는 스키마"로 통과하지 못하게 하는 대조군이다.
  it('게시 섹션 메타와 이어보기를 담은 응답을 파싱한다', () => {
    const parsed = mainPageSchema.parse(validMainPage())

    expect(parsed.guideSections).toStrictEqual([validSection()])
    expect(parsed.recentlyViewedGuides).toStrictEqual([validRecentGuide()])
  })

  // nullable 쪽 경계 — 부제 미저작은 정상 값이다. `.optional()`로 잘못 쓰면 null이 throw가 된다.
  it('섹션 부제가 null이어도 파싱한다', () => {
    const parsed = mainPageSchema.parse(
      validMainPage({
        guideSections: [validSection({ sectionSubtitle: null })],
      }),
    )

    expect(parsed.guideSections[0].sectionSubtitle).toBeNull()
  })

  // 게시 섹션 0은 오류가 아니라 정상 응답이다 — 화면에서는 큐레이션 영역을 안내 없이 비운다.
  it('게시 섹션이 하나도 없는 응답을 파싱한다', () => {
    const parsed = mainPageSchema.parse(validMainPage({ guideSections: [] }))

    expect(parsed.guideSections).toStrictEqual([])
  })

  // 비로그인의 정상 형태다. `.min(1)`을 실수로 붙이면 비로그인 응답이 전부 하드 실패가 된다.
  it('이어보기가 빈 배열이어도 파싱한다', () => {
    const parsed = mainPageSchema.parse(
      validMainPage({ recentlyViewedGuides: [] }),
    )

    expect(parsed.recentlyViewedGuides).toStrictEqual([])
  })

  // "`displayOrder`는 정렬 키일 뿐이다 — 값의 절대치·최소값에 의미가 없다."
  // `.min(0)`·연속성 같은 제약을 붙이면 서버 재편성이 FE를 깨뜨린다.
  it('displayOrder가 0-base든 1-base든 띄엄띄엄한 값이든 파싱한다', () => {
    const parsed = mainPageSchema.parse(
      validMainPage({
        guideSections: [
          validSection({ slug: 'a', displayOrder: 0 }),
          validSection({ slug: 'b', displayOrder: 1 }),
          validSection({ slug: 'c', displayOrder: 90 }),
        ],
      }),
    )

    expect(parsed.guideSections.map((section) => section.slug)).toStrictEqual([
      'a',
      'b',
      'c',
    ])
  })

  // slug가 조회 키다 — 없으면 그 섹션의 items를 부를 URL이 성립하지 않는다.
  it('섹션 slug가 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({ guideSections: [omit(validSection(), 'slug')] }),
      ),
    ).toThrow()
  })

  // 빈 문자열도 URL을 만들지 못한다 — 타입만 보면 통과하므로 `.min(1)`이 필요하다.
  it('섹션 slug가 빈 문자열이면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({ guideSections: [validSection({ slug: '' })] }),
      ),
    ).toThrow()
  })

  // 게시 게이트 누수가 서버 쪽 제외를 뚫고 여기까지 왔을 때의 최후 방어선이다:
  // "그래도 새어 나오면 `title` required Zod throw." 제목 없는 헤더를 그리느니 경계로 떨어뜨린다.
  it('섹션 title이 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({ guideSections: [omit(validSection(), 'title')] }),
      ),
    ).toThrow()
  })

  // 렌더 분기에는 안 쓰지만 계약상 required다 — 서버 정렬 키가 응답에 실려 있다는 사실 자체가 계약이다.
  it('섹션 displayOrder가 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({
          guideSections: [omit(validSection(), 'displayOrder')],
        }),
      ),
    ).toThrow()
  })

  // 소비자가 실재하는 required 필드다 — "카드 도착 전 스켈레톤 높이를 예약하는 실소비자가
  // 부트스트랩 응답에 있다." 없으면 "섹션이 자리 잡았다 늘어남"이 생겨 레이아웃이 흔들린다.
  it('섹션 itemCount가 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({ guideSections: [omit(validSection(), 'itemCount')] }),
      ),
    ).toThrow()
  })

  // 카드 수라서 음수가 될 수 없다. 음수를 허용하면 스켈레톤 예약 계산이 조용히 이상해진다.
  it('섹션 itemCount가 음수면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({ guideSections: [validSection({ itemCount: -1 })] }),
      ),
    ).toThrow()
  })

  // 최상위 required — 빈 배열과 필드 부재를 구분한다.
  it('guideSections 필드 자체가 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(omit(validMainPage(), 'guideSections')),
    ).toThrow()
  })

  // "비로그인이면 빈 배열이고 필드 자체는 항상 존재한다." 빈 배열과 필드 부재는 다른 상태다.
  // 이 구분이 무너지면 FDH-101이 캐시에서 필드를 읽을 때 undefined를 만난다.
  it('recentlyViewedGuides 필드 자체가 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(omit(validMainPage(), 'recentlyViewedGuides')),
    ).toThrow()
  })

  // 이어보기 원소도 required 3필드가 계약이다 — 렌더는 FDH-101 소관이지만 계약은 이 슬라이스가 진다.
  // 커버 없이 게시된 작품은 정상 값이다 — 이 한 건이 부트스트랩 전체를 하드 실패시키면 안 된다.
  it('이어보기 원소의 coverAssetUrl이 null이어도 파싱한다', () => {
    const parsed = mainPageSchema.parse(
      validMainPage({
        recentlyViewedGuides: [validRecentGuide({ coverAssetUrl: null })],
      }),
    )

    expect(parsed.recentlyViewedGuides[0].coverAssetUrl).toBeNull()
  })

  it('이어보기 원소의 coverAssetUrl이 없으면 throw 한다', () => {
    expect(() =>
      mainPageSchema.parse(
        validMainPage({
          recentlyViewedGuides: [omit(validRecentGuide(), 'coverAssetUrl')],
        }),
      ),
    ).toThrow()
  })

  // 판별자(`layout`·`type`·`cardType`)·페이지네이션(`totalCount`·`hasMore`)은 계약에 없다.
  // Zod 기본 동작이 여분 키를 벗겨내는데, `.passthrough()`로 열어 두면 FE가 그것으로 분기하는
  // 코드가 자라날 수 있다 — 계약에 없는 값은 애초에 손에 잡히지 않게 한다.
  it('계약에 없는 필드는 파싱 결과에 실리지 않는다', () => {
    const parsed = mainPageSchema.parse(
      validMainPage({
        totalCount: 3,
        guideSections: [validSection({ layout: 'carousel', id: 7 })],
      }),
    )

    expect(parsed).not.toHaveProperty('totalCount')
    expect(parsed.guideSections[0]).not.toHaveProperty('layout')
    expect(parsed.guideSections[0]).not.toHaveProperty('id')
  })
})
