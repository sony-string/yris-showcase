import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { curationSections, setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { setIntersecting } from '@/test/intersection-observer'
import { useAuthStore } from '@/stores/auth-store'
import { markSessionHint } from '@/lib/session-hint'
import { ANIME_GUIDE_ANCHOR_ID } from '@/lib/anchors'
import { i18n } from '@/lib/i18n'
import type { MainPage } from '@/schemas/main-page'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 메인 페이지 통합 테스트 — 큐레이션 렌더·빈 상태·부분 실패 격리·auth 게이트.
 *
 * 치수와 레이아웃 시프트는 jsdom이 계산하지 않아 E2E 몫이다(`e2e/main-curation.spec.ts`).
 *
 * **문구 자체는 검증하지 않는다** — 접근 가능 이름은 번들 값(`ko.json`)이나 픽스처가 심은 값을
 * 참조한다(셸 슬라이스가 세운 관행).
 *
 * 기본 성공은 공용 핸들러(`src/mocks/handlers.ts`)가 담당하고, 데이터 형태가 케이스의 입력인
 * 경우에만 `server.use()`로 덮는다 — "에러 케이스는 테스트 안에서 `server.use()`로 덮는다".
 */

/**
 * 이 파일이 실제로 나간 요청 URL 목록.
 *
 * "발사하지 않는다"류의 단언(빈 섹션 · auth 게이트)은 화면만 봐서는 확인할 수 없다 —
 * 렌더 결과가 같아도 요청이 나갔을 수 있기 때문이다. MSW 이벤트로 실제 요청을 센다.
 */
const requestedUrls: string[] = []

beforeEach(() => {
  requestedUrls.length = 0
  server.events.on('request:start', ({ request }) => {
    requestedUrls.push(request.url)
  })
})

afterEach(() => {
  // 전역 setup은 핸들러만 되돌린다 — 이벤트 리스너는 이 파일이 직접 걷어야 누적되지 않는다.
  // 이벤트명을 반드시 지정한다: 인자 없이 부르면 MSW 서버의 **모든 이벤트의 모든 리스너**가
  // 날아가, 나중에 setup.ts가 진단용 리스너를 달면 이 파일이 그것을 조용히 죽인다.
  server.events.removeAllListeners('request:start')
})

/** auth 확정(비로그인) — 3상태 중 `isSessionResolved && !accessToken`. */
function givenAnonymousSession() {
  useAuthStore.getState().clear()
}

/**
 * auth 확정(로그인) — 3상태 중 `isSessionResolved && accessToken`.
 *
 * 목 서버의 로그인 여부도 함께 세운다: FDH-105가 부팅 refresh를 들고 오면서, 스토어에 토큰만
 * 심어 두면 곧이어 도착하는 401이 그것을 도로 비운다(누가 먼저 끝나느냐에 따라 결과가 갈렸다).
 */
function givenSignedInSession() {
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

/** 부트스트랩 섹션 메타 한 건. 케이스가 흔드는 필드만 override로 넘긴다. */
function sectionMeta(overrides: Record<string, unknown> = {}) {
  return {
    slug: 'section-a',
    title: '섹션 A',
    sectionSubtitle: null,
    displayOrder: 0,
    itemCount: 1,
    ...overrides,
  }
}

/** 카드 한 장. nullable 3개는 전부 비운 상태가 기본형이다(degrade가 예외가 아니라 일상이다). */
function card(overrides: Record<string, unknown> = {}) {
  return {
    animeId: 1,
    title: '작품 1',
    coverAssetUrl: 'https://cdn.yris.test/covers/1.jpg',
    genreCode: null,
    totalEpisodes: null,
    recommendationReason: null,
    ...overrides,
  }
}

function mockBootstrap(body: Record<string, unknown>) {
  server.use(http.get('*/v1/main', () => HttpResponse.json(body)))
}

/**
 * slug별 카드 목록.
 *
 * 목록에 없는 slug는 404다 — "부트스트랩이 준 slug만 부른다"는 전제가 깨지면 테스트가 조용히
 * 통과하는 대신 그 자리에서 드러난다.
 */
function mockSectionItems(itemsBySlug: Record<string, unknown[]>) {
  server.use(
    http.get('*/v1/curation-sections/:slug/items', ({ params }) => {
      const slug = String(params.slug)
      if (!(slug in itemsBySlug)) {
        return new HttpResponse(null, { status: 404 })
      }
      return HttpResponse.json({ items: itemsBySlug[slug] })
    }),
  )
}

/** 큐레이션 영역 루트. auth 확정 후 부트스트랩이 도착해야 나타나므로 `findBy`로 기다린다. */
function findCurationArea() {
  return screen.findByRole('region', { name: ko['curation.regionLabel'] })
}

/** 큐레이션 영역의 섹션들 — 섹션 안 캐러셀도 region이라 걸러 낸다. */
function getCurationSections(area: HTMLElement) {
  return within(area)
    .getAllByRole('region')
    .filter((region) => region.getAttribute('aria-roledescription') === null)
}

function itemsRequestCount(slug: string) {
  return requestedUrls.filter((url) =>
    url.includes(`/v1/curation-sections/${slug}/items`),
  ).length
}

describe('<HomePage />', () => {
  it('메인 화면은 사이트 제목을 화면에 보이지 않는 페이지 제목(h1)으로 둔다', async () => {
    givenAnonymousSession()

    await renderApp({ initialPath: '/' })

    const heading = screen.getByRole('heading', { level: 1 })
    expect(heading).toHaveTextContent(ko['meta.siteTitle'])
    expect(heading).toHaveClass('sr-only')
  })

  // 공용 핸들러의 기본 성공 데이터로 도는 유일한 케이스다(나머지는 데이터가 입력이라
  // server.use로 덮는다). 문구가 아니라 **구조**를 본다 — 기대 결과가 "카드 제목·커버·'가이드
  // 보기' 노출"이라, 섹션마다 카드 그리드가 있고 카드마다 그 셋이 있는지까지가 최소 구성이다.
  it('게시된 섹션이 카드 캐러셀과 함께 렌더된다', async () => {
    givenAnonymousSession()

    await renderApp({ initialPath: '/' })

    const area = await findCurationArea()
    const sections = getCurationSections(area)
    // 목의 섹션 개수를 그대로 받아 온다 — 숫자를 여기 적어 두면 목에 섹션을 하나 더 넣을 때
    // 이 케이스가 무관한 이유로 깨진다. 이 단언이 지는 것은 "목이 준 섹션이 전부 렌더된다"다.
    expect(sections).toHaveLength(curationSections.length)

    for (const section of sections) {
      // 카드는 섹션 안 캐러셀 한 줄에 놓인다 — 캐러셀의 이름은 섹션 제목에서 온다
      const title = within(section).getByRole('heading', { level: 2 })
      const carousel = within(section).getByRole('region', {
        name: `${title.textContent} 작품 목록`,
      })
      const cards = within(carousel).getAllByRole('article')
      expect(cards.length).toBeGreaterThan(0)
      for (const cardElement of cards) {
        expect(
          within(cardElement).getByRole('heading', { level: 3 }),
        ).toBeVisible()
        expect(within(cardElement).getByRole('img')).toBeVisible()
        expect(
          within(cardElement).getByRole('button', {
            name: ko['curation.card.viewGuide'],
          }),
        ).toBeVisible()
      }
    }
  })

  // "루트 요소에 셸이 export한 `ANIME_GUIDE_ANCHOR_ID` 상수를 import해 앵커 id 부여(리터럴
  // `'anime-guide'` 직접 사용 금지 — 생산자는 shell, 타깃 부착이 이 슬라이스)."
  // 리터럴을 두 벌 두면 한쪽만 바뀌었을 때 네비가 조용히 아무 데도 안 간다.
  // 스크롤 도달 여부는 jsdom이 못 재므로 E2E가 별도로 진다.
  it('큐레이션 영역 루트에 셸이 export한 앵커 id가 붙는다', async () => {
    givenAnonymousSession()

    await renderApp({ initialPath: '/' })

    expect(await findCurationArea()).toHaveAttribute(
      'id',
      ANIME_GUIDE_ANCHOR_ID,
    )
  })

  // "정렬은 서버 소유 — 응답 배열 순서 그대로 렌더하고 FE 정렬 코드를 두지 않는다."
  // 배열 순서와 displayOrder 대소를 **일부러 엇갈리게** 준다 — FE가 displayOrder로 정렬하면
  // 여기서 순서가 뒤집힌다. 정렬 코드가 없어야만 통과한다.
  it('섹션을 서버가 준 배열 순서 그대로 렌더한다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({ slug: 'later', title: '나중 섹션', displayOrder: 90 }),
        sectionMeta({ slug: 'earlier', title: '먼저 섹션', displayOrder: 0 }),
      ],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ later: [card()], earlier: [card({ animeId: 2 })] })

    await renderApp({ initialPath: '/' })

    const area = await findCurationArea()
    const headings = within(area).getAllByRole('heading', { level: 2 })
    // 개별 문구가 아니라 순서를 보는 단언이라 textContent 배열로 비교한다.
    expect(headings.map((heading) => heading.textContent)).toStrictEqual([
      '나중 섹션',
      '먼저 섹션',
    ])
  })

  // "큐레이션은 전 섹션 단일 레이아웃이고 캐러셀은 이어보기 전용이다." 즉 "첫 섹션은 캐러셀,
  // 나머지는 그리드" 같은 파생 규칙이 되살아나면 첫 그리드의 클래스만 갈린다. 클래스 비교는
  // 구현에 붙는 단언이지만 "레이아웃이 상수다"를 jsdom에서 볼 수 있는 유일한 표면이다.
  //
  // **이 단언이 못 하는 것 두 가지**를 알고 쓴다: ① 유틸 클래스 순서가 조건부로만 바뀌어도 깨진다
  // ② 서로 다른 컴포넌트가 우연히 같은 클래스를 가지면 통과한다. 그리고 Set 크기 비교는 표본이
  // 1개 이하면 **항상 1**이라 공허하게 통과하므로, 섹션이 실제로 여럿 렌더됐는지를 먼저 못박는다.
  it('모든 섹션이 같은 카드 캐러셀 레이아웃으로 렌더된다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({ slug: 'a', title: '섹션 A', displayOrder: 0 }),
        sectionMeta({ slug: 'b', title: '섹션 B', displayOrder: 1 }),
        sectionMeta({ slug: 'c', title: '섹션 C', displayOrder: 2 }),
      ],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ a: [card()], b: [card()], c: [card()] })

    await renderApp({ initialPath: '/' })

    const area = await findCurationArea()
    const carousels = getCurationSections(area).map((section) =>
      within(section).getByRole('region'),
    )

    expect(carousels).toHaveLength(3)
    expect(new Set(carousels.map((carousel) => carousel.className)).size).toBe(
      1,
    )
  })

  // "같은 섹션 집합을 [0,1,2] / [1,2,3] / [10,20,30] 세 형태로 → 세 경우의 렌더 결과가 동일.
  // 한 번만 렌더하면 "0-base를 전제한 코드"(예: displayOrder를 인덱스로 쓰는 것)가 통과한다.
  // 세 번 렌더해야 하므로 각 회차를 unmount 하고 제목 배열만 뽑아 비교한다.
  it('displayOrder가 0-base든 1-base든 띄엄띄엄한 값이든 렌더 결과가 같다', async () => {
    const renderWith = async (orders: number[]) => {
      givenAnonymousSession()
      mockBootstrap({
        guideSections: orders.map((displayOrder, index) =>
          sectionMeta({
            slug: `s${index}`,
            title: `섹션 ${index}`,
            displayOrder,
          }),
        ),
        recentlyViewedGuides: [],
      })
      mockSectionItems({ s0: [card()], s1: [card()], s2: [card()] })

      const { unmount } = await renderApp({ initialPath: '/' })
      const area = await findCurationArea()
      const titles = within(area)
        .getAllByRole('heading', { level: 2 })
        .map((heading) => heading.textContent)
      unmount()
      return titles
    }

    const zeroBased = await renderWith([0, 1, 2])
    const oneBased = await renderWith([1, 2, 3])
    const gapped = await renderWith([10, 20, 30])

    expect(oneBased).toStrictEqual(zeroBased)
    expect(gapped).toStrictEqual(zeroBased)
  })

  // "섹션 헤더 부제 유무 분기(null = 1줄, 높이 미예약)" — 부제 노드를 **DOM에서 지우는 것**이
  // 계약이다. 빈 노드를 남기고 텍스트만 비우면 head-copy의 gap이 그대로 남아 헤더 높이가
  // 어긋난다(Figma 실측 h60→h36). 높이 자체는 jsdom이 못 재므로 여기선 노드 유무만 보고,
  // 높이는 E2E가 잇는다.
  it('부제가 없는 섹션은 부제 행이 DOM에 없다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({
          slug: 'with-subtitle',
          title: '부제 있는 섹션',
          sectionSubtitle: '부제 문구',
          displayOrder: 0,
        }),
        sectionMeta({
          slug: 'without-subtitle',
          title: '부제 없는 섹션',
          sectionSubtitle: null,
          displayOrder: 1,
        }),
      ],
      recentlyViewedGuides: [],
    })
    mockSectionItems({
      'with-subtitle': [card()],
      'without-subtitle': [card()],
    })

    await renderApp({ initialPath: '/' })
    await findCurationArea()

    const withSubtitle = screen.getByRole('region', { name: '부제 있는 섹션' })
    const withoutSubtitle = screen.getByRole('region', {
      name: '부제 없는 섹션',
    })

    expect(within(withSubtitle).getByText('부제 문구')).toBeVisible()
    expect(
      within(withoutSubtitle).queryByText('부제 문구'),
    ).not.toBeInTheDocument()
  })

  // nullable 누락은 **필드만 생략**이지 카드 소거가 아니다.
  // 카드 전체를 조건부 렌더하는 구현이면 여기서 카드가 사라진다. 장르 라벨이 안 뜨는 것까지
  // 함께 봐서 "빈 값을 빈 문자열로 그리는" 절충도 막는다.
  it('카드의 선택 필드가 비어 있어도 제목·커버·가이드 보기는 정상 렌더된다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'degrade', title: '축약 섹션' })],
      recentlyViewedGuides: [],
    })
    mockSectionItems({
      degrade: [
        card({
          animeId: 11,
          title: '선택 필드 없는 작품',
          genreCode: null,
          totalEpisodes: null,
          recommendationReason: null,
        }),
      ],
    })

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()

    const cardElement = within(area).getByRole('article')
    expect(
      within(cardElement).getByRole('heading', {
        level: 3,
        name: '선택 필드 없는 작품',
      }),
    ).toBeVisible()
    expect(
      within(cardElement).getByRole('img', { name: '선택 필드 없는 작품' }),
    ).toBeVisible()
    expect(
      within(cardElement).getByRole('button', {
        name: ko['curation.card.viewGuide'],
      }),
    ).toBeVisible()
    expect(
      within(cardElement).queryByText(ko['genre.action']),
    ).not.toBeInTheDocument()
  })

  // "추천 이유 null = 행 collapse" — 빈 줄·예약 높이를 남기지 않는다.
  // 값이 있는 카드를 같은 섹션에 둬서 대조군으로 쓴다 — 그쪽에서 장르·총 화수가 뜨는 것까지
  // 확인하면 "선택 메타를 통째로 안 그리는" 구현이 통과하지 못한다.
  it('추천 이유가 null인 카드는 추천 이유 행이 DOM에 없다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({ slug: 'mixed', title: '섞인 섹션', itemCount: 2 }),
      ],
      recentlyViewedGuides: [],
    })
    mockSectionItems({
      mixed: [
        card({
          animeId: 21,
          title: '이유 있는 작품',
          genreCode: 'action',
          totalEpisodes: 24,
          recommendationReason: '1화부터 세계관이 열린다',
        }),
        card({ animeId: 22, title: '이유 없는 작품' }),
      ],
    })

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()

    const [withReason, withoutReason] = within(area).getAllByRole('article')

    expect(
      within(withReason).getByText('1화부터 세계관이 열린다'),
    ).toBeVisible()
    expect(within(withReason).getByText(ko['genre.action'])).toBeVisible()
    // 보간이 들어간 문구는 번들 원문이 아니라 i18n이 만든 결과 문자열과 비교해야 한다.
    expect(
      within(withReason).getByText(
        i18n.t('curation.card.totalEpisodes', { episodes: 24 }),
      ),
    ).toBeVisible()
    expect(
      within(withoutReason).queryByText('1화부터 세계관이 열린다'),
    ).not.toBeInTheDocument()
  })

  // `genreCode`는 **nullable이지 열거 확정이 아니다** — 값 집합의 소유가 어드민이라 코드가
  // 늘어나는 것은 정상 운영이고, 그때 서버는 멀쩡한데 프론트만 깨진다. 번들에 없는 키를 그대로
  // 그리면 화면에 `genre.romance` 같은 i18n 키가 노출된다(명백한 버그이고 사용자에게 보인다).
  //
  // **이 케이스는 "미지 코드는 장르 배지를 생략한다"로 고정한다.** 코드 원문 노출을 택하려면
  // 그건 표시 문구 결정이라 PRD가 정해야 하고, 그때 이 케이스를 그 쪽으로 바꾼다.
  // STUB(FDH-26): 미지 장르 코드의 표시 규칙(생략 vs 코드 원문)이 미결 ·
  // 회수조건: 장르 값 집합·표시 문구가 PRD에 확정되면 그 결정대로 단언을 바꾼다.
  it('번들에 없는 장르 코드는 배지를 생략하고 카드는 정상 렌더된다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({ slug: 'unknown-genre', title: '미지 장르 섹션' }),
      ],
      recentlyViewedGuides: [],
    })
    mockSectionItems({
      'unknown-genre': [
        card({
          animeId: 31,
          title: '장르 코드가 낯선 작품',
          genreCode: 'romance',
          totalEpisodes: 12,
        }),
      ],
    })

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()

    const cardElement = within(area).getByRole('article')
    // 카드 자체는 살아 있다 — 미지 코드는 degrade지 실패가 아니다.
    expect(
      within(cardElement).getByRole('heading', {
        level: 3,
        name: '장르 코드가 낯선 작품',
      }),
    ).toBeVisible()
    expect(
      within(cardElement).getByText(
        i18n.t('curation.card.totalEpisodes', { episodes: 12 }),
      ),
    ).toBeVisible()
    // 키 문자열도, 코드 원문도 화면에 없다.
    expect(within(cardElement).queryByText(/genre\./)).not.toBeInTheDocument()
    expect(within(cardElement).queryByText('romance')).not.toBeInTheDocument()
  })

  // "`itemCount`가 0인 섹션이면 그 섹션을 안내 없이 렌더에서 생략하고 섹션별 items 조회도
  // 발사하지 않는다." 화면에서 숨기기만 하고 요청은 그대로 나가면 1+N의 N이 헛되이 늘고,
  // 서버는 어차피 빈 배열을 준다.
  // 정상 섹션 요청이 1회인 것도 함께 봐서 "아무 요청도 안 나가는" 구현으로 통과하지 못하게 한다.
  it('itemCount가 0인 섹션은 렌더에서 생략되고 items 조회도 발사하지 않는다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({ slug: 'filled', title: '채워진 섹션', itemCount: 1 }),
        sectionMeta({
          slug: 'empty',
          title: '빈 섹션',
          displayOrder: 1,
          itemCount: 0,
        }),
      ],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ filled: [card()], empty: [] })

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()

    expect(
      within(area).getByRole('region', { name: '채워진 섹션' }),
    ).toBeVisible()
    expect(
      within(area).queryByRole('region', { name: '빈 섹션' }),
    ).not.toBeInTheDocument()
    expect(itemsRequestCount('empty')).toBe(0)
    expect(itemsRequestCount('filled')).toBe(1)
  })

  it('앞의 세 섹션만 바로 카드를 부르고, 나머지 섹션은 화면 가까이 올 때 부른다', async () => {
    givenAnonymousSession()
    const slugs = ['first', 'second', 'third', 'fourth', 'fifth']
    mockBootstrap({
      guideSections: slugs.map((slug, index) =>
        sectionMeta({ slug, title: `섹션 ${slug}`, displayOrder: index }),
      ),
      recentlyViewedGuides: [],
    })
    mockSectionItems(
      Object.fromEntries(
        slugs.map((slug, index) => [
          slug,
          [card({ animeId: index + 1, title: `작품 ${slug}` })],
        ]),
      ),
    )

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()
    await screen.findByText('작품 third')

    expect(itemsRequestCount('first')).toBe(1)
    expect(itemsRequestCount('second')).toBe(1)
    expect(itemsRequestCount('third')).toBe(1)
    expect(itemsRequestCount('fourth')).toBe(0)
    expect(itemsRequestCount('fifth')).toBe(0)
    // 아직 부르지 않은 섹션도 제목은 제자리에 서 있다 — 카드가 와도 아래 섹션이 밀리지 않게.
    expect(
      within(area).getByRole('heading', { name: '섹션 fourth' }),
    ).toBeVisible()
    expect(screen.queryByText('작품 fourth')).not.toBeInTheDocument()

    act(() => setIntersecting(true))

    expect(await screen.findByText('작품 fourth')).toBeVisible()
    expect(await screen.findByText('작품 fifth')).toBeVisible()
    expect(itemsRequestCount('fourth')).toBe(1)
    expect(itemsRequestCount('fifth')).toBe(1)
  })

  it('한 번 부른 섹션은 화면에서 멀어져도 카드를 다시 부르거나 지우지 않는다', async () => {
    givenAnonymousSession()
    const slugs = ['first', 'second', 'third', 'fourth']
    mockBootstrap({
      guideSections: slugs.map((slug, index) =>
        sectionMeta({ slug, title: `섹션 ${slug}`, displayOrder: index }),
      ),
      recentlyViewedGuides: [],
    })
    mockSectionItems(
      Object.fromEntries(
        slugs.map((slug, index) => [
          slug,
          [card({ animeId: index + 1, title: `작품 ${slug}` })],
        ]),
      ),
    )

    await renderApp({ initialPath: '/' })
    await findCurationArea()
    act(() => setIntersecting(true))
    await screen.findByText('작품 fourth')

    act(() => setIntersecting(false))

    expect(screen.getByText('작품 fourth')).toBeVisible()
    expect(itemsRequestCount('fourth')).toBe(1)
  })

  it('다른 화면에 갔다가 돌아오면 이미 받은 섹션은 화면 가까이 오기 전에도 바로 그린다', async () => {
    givenAnonymousSession()
    const slugs = ['first', 'second', 'third', 'fourth']
    mockBootstrap({
      guideSections: slugs.map((slug, index) =>
        sectionMeta({ slug, title: `섹션 ${slug}`, displayOrder: index }),
      ),
      recentlyViewedGuides: [],
    })
    mockSectionItems(
      Object.fromEntries(
        slugs.map((slug, index) => [
          slug,
          [card({ animeId: index + 1, title: `작품 ${slug}` })],
        ]),
      ),
    )

    const { router } = await renderApp({ initialPath: '/' })
    await findCurationArea()
    act(() => setIntersecting(true))
    await screen.findByText('작품 fourth')

    await act(() => router.navigate({ to: '/anime' }))
    act(() => setIntersecting(false))
    await act(() => router.navigate({ to: '/' }))
    await findCurationArea()

    expect(await screen.findByText('작품 fourth')).toBeVisible()
  })

  // "부트스트랩이 200 + `guideSections: []`(게시 섹션 0)이면 큐레이션 영역에 안내 없이
  // 아무것도 렌더하지 않는다(오류 아님)." `alert`가 없는지까지 보는 이유는 "아무것도 없습니다"
  // 같은 안내를 넣는 것이 흔한 절충이기 때문이다.
  //
  // 영역 루트를 **남기는 것**은 스펙에 없는 판단이다: 없애면 셸 네비 '애니 가이드'가 가리킬
  // 타깃이 사라져 앵커가 죽는다.
  it('게시 섹션이 하나도 없으면 큐레이션 영역에 안내 없이 아무것도 그리지 않는다', async () => {
    givenAnonymousSession()
    mockBootstrap({ guideSections: [], recentlyViewedGuides: [] })

    await renderApp({ initialPath: '/' })

    const area = await findCurationArea()
    expect(within(area).queryAllByRole('region')).toHaveLength(0)
    expect(within(area).queryByRole('alert')).not.toBeInTheDocument()
  })

  // 부트스트랩 실패는 all-or-nothing이다 — 섹션 메타가 없으면 어떤 items도 못 부른다.
  // 핵심은 **경계의 위치**다: loader가 throw하면 라우트 errorComponent가 잡아 셸까지 에러
  // 화면으로 교체되므로, loader를 non-throwing으로 감싸는 책임이 이 슬라이스에 있다.
  // 그래서 셸 생존과 함께 **셸 에러 화면이 뜨지 않았음**을 반대편에서 확인한다.
  it('부트스트랩이 실패하면 메인 본문만 오류가 되고 셸은 살아남는다', async () => {
    givenAnonymousSession()
    server.use(
      http.get('*/v1/main', () => new HttpResponse(null, { status: 500 })),
    )

    await renderApp({ initialPath: '/' })

    const main = screen.getByRole('main')
    const failure = await within(main).findByRole('alert')
    expect(failure).toHaveTextContent(ko['main.error.message'])
    expect(
      within(main).getByRole('button', { name: ko['main.error.retry'] }),
    ).toBeVisible()

    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()
    expect(
      screen.queryByRole('heading', { name: ko['error.boundary.title'] }),
    ).not.toBeInTheDocument()
  })

  // "격리 단위가 {큐레이션, 이어보기} → 섹션으로 바뀌었다" — 계약을 부트스트랩 1 + 섹션별 N으로
  // 쪼갠 이유 그 자체다.
  // 실패 섹션과 정상 섹션을 한 화면에 두고, 정상 쪽 카드가 실제로 도착하는지까지 본다 —
  // 경계를 섹션 목록 바깥에 두면 여기서 정상 섹션도 함께 사라진다.
  it('한 섹션의 카드 조회가 실패하면 그 섹션만 오류가 되고 다른 섹션은 살아남는다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({ slug: 'broken', title: '실패 섹션', displayOrder: 0 }),
        sectionMeta({ slug: 'healthy', title: '정상 섹션', displayOrder: 1 }),
      ],
      recentlyViewedGuides: [],
    })
    server.use(
      http.get('*/v1/curation-sections/:slug/items', ({ params }) =>
        params.slug === 'broken'
          ? new HttpResponse(null, { status: 500 })
          : HttpResponse.json({ items: [card({ title: '살아남은 작품' })] }),
      ),
    )

    await renderApp({ initialPath: '/' })
    await findCurationArea()

    const broken = screen.getByRole('region', { name: '실패 섹션' })
    expect(await within(broken).findByRole('alert')).toHaveTextContent(
      ko['curation.section.error.message'],
    )

    const healthy = screen.getByRole('region', { name: '정상 섹션' })
    expect(
      await within(healthy).findByRole('heading', {
        level: 3,
        name: '살아남은 작품',
      }),
    ).toBeVisible()
    expect(screen.getByRole('banner')).toBeVisible()
  })

  // 위 케이스가 오류 **표시**까지라면 이쪽은 오류 **회복**이다 — 재시도 버튼이 보이기만 하고
  // 실제로 다시 부르지 않는(에러바운더리 reset 없이 라벨만 있는) 구현을 막는다.
  // 클릭 전에 핸들러를 성공으로 갈아 끼워, 재요청이 실제로 나갔을 때만 카드가 도착하게 한다.
  it('실패한 섹션은 재시도로 복구된다', async () => {
    givenAnonymousSession()
    const user = userEvent.setup()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'flaky', title: '깜빡이는 섹션' })],
      recentlyViewedGuides: [],
    })
    server.use(
      http.get(
        '*/v1/curation-sections/:slug/items',
        () => new HttpResponse(null, { status: 500 }),
      ),
    )

    await renderApp({ initialPath: '/' })
    const section = screen.getByRole('region', { name: '깜빡이는 섹션' })
    await within(section).findByRole('alert')

    mockSectionItems({ flaky: [card({ title: '복구된 작품' })] })
    await user.click(
      within(section).getByRole('button', {
        name: ko['curation.section.error.retry'],
      }),
    )

    expect(
      await screen.findByRole('heading', { level: 3, name: '복구된 작품' }),
    ).toBeVisible()
  })

  // required 누락은 degrade가 아니라 Zod throw이고, 그 throw를 **어느 경계가 잡는지**가 여기서
  // 갈린다(카드니까 섹션 경계). 정상 섹션이 함께 살아남는지 보는 이유는
  // 파싱 실패가 응답 전체를 죽이는 구현(부트스트랩 캐시에 섞어 파싱하는 형태)을 막기 위해서다.
  it('카드 required 필드가 누락되면 그 섹션 경계가 잡는다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        sectionMeta({
          slug: 'contract-break',
          title: '계약 위반 섹션',
          displayOrder: 0,
        }),
        sectionMeta({ slug: 'healthy', title: '정상 섹션', displayOrder: 1 }),
      ],
      recentlyViewedGuides: [],
    })
    server.use(
      http.get('*/v1/curation-sections/:slug/items', ({ params }) =>
        params.slug === 'contract-break'
          ? HttpResponse.json({
              items: [
                {
                  animeId: 31,
                  coverAssetUrl: 'https://cdn.yris.test/covers/31.jpg',
                  genreCode: null,
                  totalEpisodes: null,
                  recommendationReason: null,
                },
              ],
            })
          : HttpResponse.json({ items: [card({ title: '정상 작품' })] }),
      ),
    )

    await renderApp({ initialPath: '/' })
    await findCurationArea()

    const broken = screen.getByRole('region', { name: '계약 위반 섹션' })
    expect(await within(broken).findByRole('alert')).toHaveTextContent(
      ko['curation.section.error.message'],
    )
    expect(
      await screen.findByRole('heading', { level: 3, name: '정상 작품' }),
    ).toBeVisible()
  })

  // 같은 하드 실패라도 부트스트랩 쪽이면 잡는 경계가 본문 전체다.
  // 두 케이스를 갈라 둬야 "경계를 하나만 뒀다"가 실패로 드러난다.
  it('부트스트랩 섹션의 required 필드가 누락되면 메인 본문 경계가 잡는다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [
        { title: 'slug 없는 섹션', displayOrder: 0, itemCount: 1 },
      ],
      recentlyViewedGuides: [],
    })

    await renderApp({ initialPath: '/' })

    const main = screen.getByRole('main')
    expect(await within(main).findByRole('alert')).toHaveTextContent(
      ko['main.error.message'],
    )
    expect(screen.getByRole('banner')).toBeVisible()
  })

  // "`coverAssetUrl`은 서버가 조립한 절대 URL이라 FE는 prepend 없이 그대로
  // `<img src={coverAssetUrl} alt={title}>`로 렌더한다. `VITE_ASSET_BASE` 종속·조립 코드를 두지
  // 않는다." 목의 기본 도메인과 다른 도메인을 일부러 써서 prepend가 끼면 문자열이 어긋나게 만든다.
  it('커버는 서버가 준 절대 URL 그대로 렌더된다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'cover', title: '커버 섹션' })],
      recentlyViewedGuides: [],
    })
    mockSectionItems({
      cover: [
        card({
          title: '커버 작품',
          coverAssetUrl: 'https://cdn.example/a/b.jpg',
        }),
      ],
    })

    await renderApp({ initialPath: '/' })
    await findCurationArea()

    expect(screen.getByRole('img', { name: '커버 작품' })).toHaveAttribute(
      'src',
      'https://cdn.example/a/b.jpg',
    )
  })

  it('큐레이션 카드의 커버는 화면 가까이 올 때 받는다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'cover', title: '커버 섹션' })],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ cover: [card({ title: '커버 작품' })] })

    await renderApp({ initialPath: '/' })
    await findCurationArea()

    expect(
      await screen.findByRole('img', { name: '커버 작품' }),
    ).toHaveAttribute('loading', 'lazy')
  })

  it('커버 없는 작품의 카드는 섹션에 남고 커버 자리에 「커버 준비 중」 자리표시가 선다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'cover', title: '커버 섹션' })],
      recentlyViewedGuides: [],
    })
    mockSectionItems({
      cover: [card({ title: '커버 없는 작품', coverAssetUrl: null })],
    })

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()

    expect(
      await within(area).findByRole('heading', { name: '커버 없는 작품' }),
    ).toBeInTheDocument()
    expect(within(area).getByText(ko['cover.pending'])).toBeInTheDocument()
    expect(within(area).queryByRole('img')).not.toBeInTheDocument()
    expect(
      within(area).getByRole('button', { name: ko['curation.card.viewGuide'] }),
    ).toBeInTheDocument()
  })

  it('커버 그림을 불러오지 못한 카드는 커버 자리에 「커버를 불러오지 못했어요」 표시가 선다', async () => {
    givenAnonymousSession()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'cover', title: '커버 섹션' })],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ cover: [card({ title: '커버 작품' })] })

    await renderApp({ initialPath: '/' })
    const area = await findCurationArea()
    // 그림 로드 실패는 브라우저가 내는 이벤트라 userEvent로 만들 수 없다.
    fireEvent.error(await within(area).findByRole('img', { name: '커버 작품' }))

    expect(within(area).getByText(ko['cover.loadFailed'])).toBeInTheDocument()
    expect(
      within(area).queryByText(ko['cover.pending']),
    ).not.toBeInTheDocument()
  })

  // **Given은 "부팅 refresh가 아직 안 끝난 구간"이다.** FDH-105 도착 전에는 아무도 세션을
  // 확정하지 않아서 세션 헬퍼를 부르지 않는 것만으로 미확정이 성립했다. 이제는 `__root`가
  // 부팅 refresh를 돌리므로, 응답을 붙잡아 둬야 그 구간이 실재한다 — 붙잡지 않으면 렌더가
  // 끝나기 전에 확정돼 이 케이스의 전제가 사라진다(관측 2026-07-27).
  // "부트스트랩이 `recentlyViewedGuides`을 함께 싣기 때문에 요청 시점에 인증 상태가 확정돼
  // 있어야 한다 — 미확정에 쏘면 로그인 사용자에게 빈 이어보기가 내려오고 확정 후 재요청 왕복 +
  // 섹션 삽입 시프트가 난다."
  // 화면 부재만 보면 "요청은 나가고 렌더만 미룬" 구현이 통과하므로 요청 수를 함께 센다.
  //
  // **미확정 구간과 확정 구간을 한 케이스로 묶는다.** 미확정 구간의 단언은 전부 부정형이라
  // "올바르게 보류함"과 "아직 아무것도 안 만듦"을 구별하지 못한다 — 실제로 이 파일에서 그 케이스
  // 하나만 구현 0줄 상태에서 초록이었다(측정 2026-07-25). 확정 이후의 긍정 단언을 같은 케이스가
  // 함께 지면 미구현에서 반드시 실패한다. 뒤쪽 단언은 게이트가 **열리는지**도 함께 본다 —
  // 미확정 단언만 있으면 "영원히 보류"도 통과한다. 요청이 정확히 1회인 것까지 확인해 확정 전후로
  // 두 번 쏘는 구현을 막는다.
  it('auth가 확정되기 전에는 부트스트랩을 발사하지 않고, 확정되면 발사하며 본문을 렌더한다', async () => {
    // 끝나지 않는 refresh — 부팅이 왕복 중인 상태에 화면을 고정한다. 부팅이 refresh를 보내려면
    // 로그인 흔적이 있어야 한다(FDH-234 SD-33).
    markSessionHint()
    server.use(http.post('*/auth/refresh', () => new Promise<never>(() => {})))

    await renderApp({ initialPath: '/' })

    expect(
      screen.queryByRole('region', { name: ko['curation.regionLabel'] }),
    ).not.toBeInTheDocument()
    expect(
      requestedUrls.filter((url) => url.includes('/v1/main?')),
    ).toHaveLength(0)

    // "셸은 즉시 렌더하되 부트스트랩을 발사하지 않고 메인 본문 렌더를 보류한다."
    expect(screen.getByRole('banner')).toBeVisible()
    expect(screen.getByRole('contentinfo')).toBeVisible()

    act(() => {
      useAuthStore.getState().clear()
    })

    expect(await findCurationArea()).toBeVisible()
    await waitFor(() => {
      expect(
        requestedUrls.filter((url) => url.includes('/v1/main?')),
      ).toHaveLength(1)
    })
  })

  // 비로그인 이어보기는 401이 아니라 빈 배열이라는 계약을 캐시에서 확인한다.
  // 이어보기는 FDH-101이 렌더하므로 화면에 없다 — 이 슬라이스가 지는 것은 "캐시에 실린다"까지다.
  it('비로그인 부트스트랩의 이어보기는 빈 배열이다', async () => {
    givenAnonymousSession()

    const { queryClient } = await renderApp({ initialPath: '/' })
    await findCurationArea()

    const cached = queryClient.getQueryData<MainPage>(['main-page', 'ko'])
    expect(cached?.recentlyViewedGuides).toStrictEqual([])
  })

  // 로그인 쪽 — 값이 있을 때 그것이 **버려지지 않고** 캐시에 남는지 본다.
  // 스키마가 이 필드를 벗겨 내거나 파싱에서 빠뜨리면 FDH-101이 읽을 것이 사라진다.
  // 화면 단언이 아니라 캐시 단언인 이유가 여기 있다 — 렌더 소유자가 다른 슬라이스다.
  it('로그인 부트스트랩의 이어보기가 캐시에 실려 FDH-101이 읽을 수 있다', async () => {
    givenSignedInSession()
    mockBootstrap({
      guideSections: [sectionMeta({ slug: 'section-a', title: '섹션 A' })],
      recentlyViewedGuides: [
        {
          animeId: 7,
          title: '이어보던 작품',
          coverAssetUrl: 'https://cdn.yris.test/covers/7.jpg',
        },
      ],
    })
    mockSectionItems({ 'section-a': [card()] })

    const { queryClient } = await renderApp({ initialPath: '/' })
    await findCurationArea()

    const cached = queryClient.getQueryData<MainPage>(['main-page', 'ko'])
    expect(
      cached?.recentlyViewedGuides.map((guide) => guide.animeId),
    ).toStrictEqual([7])
  })
})

/**
 * 이어보기 섹션 (FDH-101) — SPEC-FDH-26-recent-viewed-guides §4 케이스 1·2·4~8·12~14.
 *
 * 이어보기는 부트스트랩 캐시의 한 필드라 별도 목이 없다 — 케이스 입력은 전부 부트스트랩 목의
 * `recentlyViewedGuides`를 `server.use()`로 덮어 만든다. #3(언어 스코프 무효화)은 키 소유자
 * FDH-99의 케이스라 여기 없다. #12b(스크롤·포커스 링)는 E2E 몫이다.
 */
describe('이어보기 섹션', () => {
  /** 이어보기 카드 n개를 담은 부트스트랩 목 — 큐레이션 섹션은 기본 한 벌을 유지한다. */
  function mockBootstrapWithRecentGuides(count: number, lang = 'ko') {
    const guides = Array.from({ length: count }, (_, index) => ({
      animeId: index + 1,
      title: `${lang === 'ko' ? '최근 작품' : 'Recent title'} ${index + 1}`,
      coverAssetUrl: `https://cdn.yris.test/covers/recent-${index + 1}.webp`,
    }))
    mockBootstrap({
      guideSections: [sectionMeta()],
      recentlyViewedGuides: guides,
    })
    mockSectionItems({ 'section-a': [card()] })
    return guides
  }

  function findRecentGuidesSection() {
    return screen.findByRole('region', { name: ko['recentGuides.title'] })
  }

  /** 인덱스 접근의 undefined를 테스트 실패로 바꾼다 — non-null 단언 금지 규약의 테스트판 우회다. */
  function pick<T>(items: T[], index: number): T {
    const item = items[index]
    if (item === undefined) {
      throw new Error(`픽스처 ${index}번이 없다 — 목 생성 개수를 확인하라`)
    }
    return item
  }

  it('진행 작품이 6개 초과인 로그인 사용자에게 최신순 상위 6개만 노출된다', async () => {
    givenSignedInSession()
    const guides = mockBootstrapWithRecentGuides(8)
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()
    const cards = within(section).getAllByRole('listitem')

    expect(cards).toHaveLength(6)
    // 서버 순서 그대로 — FE 재정렬 코드가 없다는 것까지가 계약이다.
    cards.forEach((cardElement, index) => {
      expect(cardElement).toHaveTextContent(pick(guides, index).title)
    })
    for (const hidden of guides.slice(6)) {
      expect(section).not.toHaveTextContent(hidden.title)
    }
  })

  it('카드에 진행 위치가 표시되지 않는다', async () => {
    givenSignedInSession()
    mockBootstrapWithRecentGuides(2)
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()

    // 진행 배지 부재 — 원천이 진행도가 아니라 최근 본 이력이다(7차 패스 ⑪ · US-3.4).
    expect(section).not.toHaveTextContent(/시즌/)
    expect(section).not.toHaveTextContent(/\d+화/)
  })

  it('커버가 서버 조립 절대 URL로 그대로 렌더된다', async () => {
    givenSignedInSession()
    const guides = mockBootstrapWithRecentGuides(1)
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()
    const first = pick(guides, 0)
    const cover = within(section).getByRole('img', { name: first.title })

    // prepend 없음 — asset base 소유는 BE다(D-42). FE가 붙이기 시작하면 여기서 걸린다.
    expect(cover).toHaveAttribute('src', first.coverAssetUrl)
  })

  it('커버가 없거나 불러오지 못하면 자리표시가 그려진다', async () => {
    givenSignedInSession()
    mockBootstrap({
      guideSections: [sectionMeta()],
      recentlyViewedGuides: [
        { animeId: 1, title: '커버 없는 작품', coverAssetUrl: null },
        {
          animeId: 2,
          title: '그림이 깨진 작품',
          coverAssetUrl: 'https://cdn.yris.test/covers/broken.webp',
        },
      ],
    })
    mockSectionItems({ 'section-a': [card()] })
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()
    const cards = within(section).getAllByRole('listitem')
    expect(cards).toHaveLength(2)
    // null = 준비 중 — 제목·CTA는 그대로
    expect(within(cards[0]).getByText(ko['cover.pending'])).toBeInTheDocument()
    expect(within(cards[0]).queryByRole('img')).not.toBeInTheDocument()
    expect(within(cards[0]).getByRole('link')).toBeInTheDocument()
    // 로드 실패 = 불러오지 못함(브라우저 이벤트라 userEvent로 만들 수 없다)
    fireEvent.error(
      within(cards[1]).getByRole('img', { name: '그림이 깨진 작품' }),
    )
    expect(
      within(cards[1]).getByText(ko['cover.loadFailed']),
    ).toBeInTheDocument()
  })

  it('카드 CTA 버튼 클릭 시 그 작품 가이드로 라우팅한다(스텁)', async () => {
    givenSignedInSession()
    const guides = mockBootstrapWithRecentGuides(2)
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()
    const links = within(section).getAllByRole('link')

    // CTA가 카드의 유일한 링크이고 접근성명이 작품 title 기반이다. 이동 대상 URL은 FDH-7
    // 동결이라 단언하지 않는다(스텁 — 카드당 링크 1개·이름 규약까지가 이 슬라이스 계약).
    expect(links).toHaveLength(2)
    expect(links[0]).toHaveAccessibleName(
      i18n.t('recentGuides.card.ctaLabel', { title: pick(guides, 0).title }),
    )
  })

  it('비로그인 방문자에게 이어보기 섹션이 노출되지 않는다', async () => {
    givenAnonymousSession()
    // 기본 공용 핸들러 그대로 — 비로그인(무 Authorization) 요청에 빈 배열을 내린다(401 없음).
    await renderApp({ initialPath: '/' })

    await findCurationArea()
    expect(
      screen.queryByRole('region', { name: ko['recentGuides.title'] }),
    ).not.toBeInTheDocument()
  })

  it('로그인+무이력 사용자에게 섹션이 숨겨진다', async () => {
    givenSignedInSession()
    mockBootstrap({
      guideSections: [sectionMeta()],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ 'section-a': [card()] })
    await renderApp({ initialPath: '/' })

    // 빈 섹션 숨김 — 오류 화면 없이 큐레이션은 정상이다.
    await findCurationArea()
    expect(
      screen.queryByRole('region', { name: ko['recentGuides.title'] }),
    ).not.toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('이어보기 데이터 실패 시 섹션만 숨고 큐레이션·셸은 생존한다', async () => {
    givenSignedInSession()
    // 서버가 이어보기만 비워 200으로 내린 상황 — 이어보기엔 자체 상태코드 표면이 없다.
    mockBootstrap({
      guideSections: [sectionMeta()],
      recentlyViewedGuides: [],
    })
    mockSectionItems({ 'section-a': [card()] })
    await renderApp({ initialPath: '/' })

    await findCurationArea()
    expect(screen.getByRole('banner')).toBeInTheDocument()
    expect(
      screen.queryByRole('region', { name: ko['recentGuides.title'] }),
    ).not.toBeInTheDocument()
  })

  it('카드가 키보드로 탐색 가능하다', async () => {
    const user = userEvent.setup()
    givenSignedInSession()
    mockBootstrapWithRecentGuides(3)
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()
    const links = within(section).getAllByRole('link')

    pick(links, 0).focus()
    await user.tab()
    expect(links[1]).toHaveFocus()
    await user.tab()
    expect(links[2]).toHaveFocus()
  })

  it('언어 전환 시 이어보기가 해당 언어로 재조회된다', async () => {
    givenSignedInSession()
    // 언어별로 다른 제목을 주는 목 — 재조회가 실제로 일어나야 제목이 바뀐다.
    server.use(
      http.get('*/v1/main', ({ request }) => {
        const lang = new URL(request.url).searchParams.get('lang')
        return HttpResponse.json({
          guideSections: [sectionMeta()],
          recentlyViewedGuides: [
            {
              animeId: 1,
              title: lang === 'ko' ? '한국어 제목' : 'English title',
              coverAssetUrl: 'https://cdn.yris.test/covers/1.webp',
            },
          ],
        })
      }),
    )
    mockSectionItems({ 'section-a': [card()] })
    await renderApp({ initialPath: '/', language: 'en' })

    // 초기 렌더는 en — 섹션 이름도 en 번들 값이다.
    const section = await screen.findByRole('region', {
      name: en['recentGuides.title'],
    })
    expect(section).toHaveTextContent('English title')

    await act(async () => {
      await i18n.changeLanguage('ko')
    })

    // queryKey가 ['main-page','ko']로 갈려 재조회되고 이어보기가 함께 갱신된다.
    await waitFor(() => {
      expect(
        screen.getByRole('region', { name: ko['recentGuides.title'] }),
      ).toHaveTextContent('한국어 제목')
    })
  })

  it('카드 본체는 비인터랙티브이며 중첩 인터랙티브가 없다', async () => {
    givenSignedInSession()
    mockBootstrapWithRecentGuides(2)
    await renderApp({ initialPath: '/' })

    const section = await findRecentGuidesSection()

    // 카드당 인터랙티브 요소 = CTA 링크 1개뿐 — 버튼 0개, 카드 루트에 role 없음.
    expect(within(section).getAllByRole('link')).toHaveLength(2)
    expect(within(section).queryAllByRole('button')).toHaveLength(0)
    for (const cardElement of within(section).getAllByRole('listitem')) {
      expect(cardElement).not.toHaveAttribute('role', 'link')
      expect(within(cardElement).getAllByRole('link')).toHaveLength(1)
    }
  })

  describe('가이드 준비 중 카드', () => {
    function givenPreparingSection() {
      givenAnonymousSession()
      mockBootstrap({
        guideSections: [sectionMeta({ itemCount: 2 })],
        recentlyViewedGuides: [],
      })
      mockSectionItems({
        'section-a': [
          card({
            animeId: 1,
            title: '볼 수 있는 작품',
            hasViewableGuide: true,
          }),
          card({ animeId: 2, title: '준비 중 작품', hasViewableGuide: false }),
        ],
      })
    }

    function cardOf(area: HTMLElement, title: string) {
      const found = within(area)
        .getAllByRole('article')
        .find((element) => within(element).queryByText(title) !== null)
      if (found === undefined) throw new Error(`카드 없음: ${title}`)
      return found
    }

    it('볼 수 있는 가이드가 없는 작품은 회차 선택 대신 준비 중 배지와 가이드 요청 버튼을 그린다', async () => {
      givenPreparingSection()

      await renderApp({ initialPath: '/' })

      const area = await findCurationArea()
      await within(area).findByText('준비 중 작품')
      const preparing = cardOf(area, '준비 중 작품')
      expect(
        within(preparing).getByText(ko['anime.card.preparingBadge']),
      ).toBeVisible()
      expect(
        within(preparing).queryByRole('button', {
          name: ko['curation.card.viewGuide'],
        }),
      ).not.toBeInTheDocument()
      const request = within(preparing).getByRole('button', {
        name: new RegExp(ko['anime.card.requestGuide']),
      })
      expect(request).toHaveAttribute('aria-pressed', 'false')

      const viewable = cardOf(area, '볼 수 있는 작품')
      expect(
        within(viewable).getByRole('button', {
          name: ko['curation.card.viewGuide'],
        }),
      ).toBeVisible()
      expect(
        within(viewable).queryByText(ko['anime.card.preparingBadge']),
      ).not.toBeInTheDocument()
    })

    it('가이드 요청을 누르면 요청함으로 바뀐다', async () => {
      givenPreparingSection()
      const user = userEvent.setup()

      await renderApp({ initialPath: '/' })

      const area = await findCurationArea()
      await within(area).findByText('준비 중 작품')
      const preparing = cardOf(area, '준비 중 작품')
      await waitFor(() =>
        expect(
          within(preparing).getByRole('button', {
            name: new RegExp(ko['anime.card.requestGuide']),
          }),
        ).toBeEnabled(),
      )
      await user.click(
        within(preparing).getByRole('button', {
          name: new RegExp(ko['anime.card.requestGuide']),
        }),
      )

      expect(
        await within(preparing).findByRole('button', {
          name: new RegExp(ko['anime.card.requested']),
        }),
      ).toHaveAttribute('aria-pressed', 'true')
    })
  })
})
