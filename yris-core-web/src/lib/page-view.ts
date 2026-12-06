import type { AnyRouter } from '@tanstack/react-router'
import { holdEventsUntilPageView, track, type PageType } from '@/lib/analytics'
import { isEventPagePath } from '@/routes/-event/events'

/**
 * 페이지 조회 — 경로(pathname)가 바뀔 때만 보낸다(첫 진입 포함).
 *
 * 주소창의 쿼리만 바뀌는 이동은 세지 않는다: 목록 검색어(`?q=`)는 입력 중 300ms마다 주소를 바꾸고,
 * 로그인 창(`?auth=`)·방 만들기 창(`?create=1`)도 주소 쿼리로 열린다. 이것들을 페이지 조회로 세면
 * 검색어 한 글자마다 조회가 쌓인다. GA의 「브라우저 기록 기반 페이지 변경」을 끈 이유도 같다.
 */

const PAGE_TYPE_BY_ROUTE: Record<string, PageType> = {
  '/': 'home',
  '/landing': 'landing',
  '/anime/': 'anime_list',
  '/anime/$animeId/guide/$season/$episode': 'guide',
  '/cowatch': 'cowatch_lobby',
  '/cowatch/rooms/$roomId': 'cowatch_room',
  '/cowatch_/rooms/$roomId/chat': 'cowatch_chat',
  '/cowatch_/install': 'cowatch_install',
  '/cowatch_/ended': 'cowatch_ended',
  '/cowatch_/unsupported': 'cowatch_unsupported',
  '/support': 'support',
  '/profile': 'profile',
  '/policies/terms': 'policy',
  '/policies/privacy-policy': 'policy',
  '/event/': 'event_list',
  '/event_/watch-type/': 'event',
  '/event_/watch-type/$type': 'event',
  '/event_/watch-type/all': 'event',
}

/**
 * 이벤트 화면(학생회·쿠루미와 그 아래 — `EVENT_PAGE_PATHS`)은 이벤트마다 라우트가 늘고 사라져서 위 표에 따로 적지 않고
 * 한 규칙으로 센다. `/event/` 아래라도 목록에 없는 화면(티어표 `/event/tierlists`)은 이 규칙을 타지 않는다. 이벤트를
 * 모아 보이는 목록(`/event`)은 위 표의 `event_list`다.
 */
export function pageTypeOfRoute(routeId: string): PageType | undefined {
  return (
    PAGE_TYPE_BY_ROUTE[routeId] ??
    (isEventPagePath(routeId) ? 'event' : undefined)
  )
}

/** 남기는 쿼리 — 광고 꼬리표, Google 광고 클릭 ID, 검색 진입용 언어. 그 밖(검색어 등)은 걷는다. */
function isKeptQueryKey(key: string): boolean {
  return key.startsWith('utm_') || key === 'gclid' || key === 'lang'
}

/**
 * GA에 싣는 주소 — 쿼리를 걷고 광고 꼬리표·`gclid`·`lang`만 남긴다.
 *
 * `landingSearch`는 앱이 뜨기 직전 주소의 쿼리다. 회차를 정하지 않은 가이드 주소처럼 다른 주소로
 * 바로 넘기는 경로는 넘어가면서 쿼리가 사라져서, 첫 조회에 그 꼬리표를 되살려 싣지 않으면 광고
 * 유입이 「직접」으로 잡힌다.
 */
export function cleanPageLocation(href: string, landingSearch = ''): string {
  const url = new URL(href)
  const kept = new URLSearchParams()
  for (const [key, value] of url.searchParams) {
    if (isKeptQueryKey(key)) kept.append(key, value)
  }
  for (const [key, value] of new URLSearchParams(landingSearch)) {
    if (isKeptQueryKey(key) && !kept.has(key)) kept.append(key, value)
  }
  const query = kept.toString()
  return `${url.origin}${url.pathname}${query === '' ? '' : `?${query}`}`
}

/**
 * 지금 매치에 404(라우트 notFound·전역 notFound)가 있는가.
 *
 * router-core 1.171.39에서 `router.hasNotFoundMatch()`가 빠져, 그 함수가 하던 판정을 매치에서 그대로 읽는다
 * (전역 notFound 표시가 `globalNotFound`에서 `_notFound`로 바뀌었다).
 */
function hasNotFoundMatch(router: AnyRouter): boolean {
  return router.state.matches.some(
    (match) => match.status === 'notFound' || match._notFound === true,
  )
}

export function pageTypeOf(router: AnyRouter): PageType {
  if (hasNotFoundMatch(router)) return 'not_found'
  const leaf = router.state.matches.at(-1)
  return (leaf && pageTypeOfRoute(leaf.routeId)) ?? 'not_found'
}

/**
 * 라우터 렌더 완료마다 경로를 보고 페이지 조회를 보낸다. 앱 시작에서 한 번 부른다.
 *
 * @param landingSearch 앱이 뜨기 직전 주소의 쿼리 — 라우터가 넘기기 전에 읽어 둔 값
 */
export function startPageViewTracking(
  router: AnyRouter,
  landingSearch: string,
): () => void {
  let lastPathname: string | null = null
  let pendingLandingSearch = landingSearch
  holdEventsUntilPageView()

  function sendIfPathChanged(location: { pathname: string; href: string }) {
    if (location.pathname === lastPathname) return
    lastPathname = location.pathname
    track('page_view', {
      page_type: pageTypeOf(router),
      page_location: cleanPageLocation(
        new URL(location.href, window.location.origin).href,
        pendingLandingSearch,
      ),
      page_title: document.title,
    })
    pendingLandingSearch = ''
  }

  const unsubscribeRendered = router.subscribe('onRendered', ({ toLocation }) =>
    sendIfPathChanged(toLocation),
  )
  // 어느 라우트에도 맞지 않는 주소는 루트 아래 매치가 없어 렌더 완료 신호가 오지 않는다 — 그때만
  // 해석 완료 신호로 센다.
  const unsubscribeResolved = router.subscribe(
    'onResolved',
    ({ toLocation }) => {
      if (hasNotFoundMatch(router)) sendIfPathChanged(toLocation)
    },
  )
  return () => {
    unsubscribeRendered()
    unsubscribeResolved()
  }
}
