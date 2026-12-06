import { useEffect, useRef, useState } from 'react'
import {
  createFileRoute,
  useNavigate,
  useRouterState,
} from '@tanstack/react-router'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Spinner } from '@astryxdesign/core/Spinner'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { animeListQueryOptions, currentAuthScope } from '@/api/anime'
import { useLanguage } from '@/hooks/use-language'
import { currentLanguage } from '@/lib/i18n'
import { readingHistoryAdapter, type EpisodeRef } from '@/lib/reading-history'
import { useAuthStore } from '@/stores/auth-store'
import type { AnimeCard as AnimeCardData } from '@/schemas/anime'
import { AnimeCard } from './-AnimeCard'
import { TrendingRanking } from '@/components/trending/TrendingRanking'
import { useGuideRequests } from '@/hooks/use-guide-requests'
import { useOpenGuidePicker } from '@/hooks/use-open-guide-picker'
import { Snackbar } from '@/components/Snackbar'
import { track } from '@/lib/analytics'
import { useTrackSearch } from '@/lib/search-analytics'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useAnimeListScrollTracking } from '@/hooks/use-anime-list-scroll-tracking'

const DEBOUNCE_MS = 300

const animeSearchSchema = z.object({
  q: z.string().max(100).optional().catch(undefined),
})

export const Route = createFileRoute('/anime/')({
  validateSearch: animeSearchSchema,
  loaderDeps: ({ search }) => ({ q: search.q ?? '' }),
  // 마우스 올림 미리 불러오기로 작품 목록을 받지 않는다 — 실제로 들어온 방문만 서버 기록에 남긴다.
  preload: false,
  // non-throwing 프리페치 — 실패는 라우터가 아니라 목록 영역의 인라인 오류가 담당한다(SPEC 태스크 12).
  // 첫 진입(enter)만 await해 라우터 pending이 첫 로딩을 덮는다(§3). 검색 갱신(stay)은 await하면
  // 내비게이션이 응답까지 막혀 이전 결과 유지·인라인 진행 표시(§3)가 성립하지 않는다 — 프리페치만
  // 발사하고 커밋한다(useQuery와 같은 키라 요청은 1회로 dedupe).
  // authScope는 스냅샷이다 — auth를 기다리지 않고 즉시 발사한다(ARCH LD-7 · 미확정 = anon).
  loader: ({ context, deps, cause }) => {
    const prefetch = context.queryClient
      .ensureQueryData(
        animeListQueryOptions(currentLanguage(), currentAuthScope(), deps.q),
      )
      .catch(() => undefined)
    return cause === 'enter' ? prefetch : undefined
  },
  component: AnimePage,
})

function AnimePage() {
  const { t } = useTranslation()
  useDocumentHead({
    title: t('meta.animeList.title'),
    description: t('meta.animeList.description'),
    isIndexable: true,
  })
  useAnimeListScrollTracking()
  const lang = useLanguage()
  const { q: urlQ = '' } = Route.useSearch()
  const navigate = useNavigate({ from: Route.fullPath })

  // auth 3상태 구독 — 조회는 즉시 발사하고(미확정 = anon 키) 진입 액션만 보류한다(ARCH LD-7).
  const isSessionResolved = useAuthStore((state) => state.isSessionResolved)
  const isMember = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const authScope = isMember ? 'member' : 'anon'
  const guideRequests = useGuideRequests(authScope)
  const openGuidePicker = useOpenGuidePicker()

  // 입력 버퍼는 로컬 state, 확정 검색어의 단일 원천은 URL(?q=) — 입력창이 URL을 직접 읽으면
  // 디바운스 지연 동안 값이 되감기고 캐럿이 튄다(ARCH §5).
  const [buffer, setBuffer] = useState(urlQ)
  const [composing, setComposing] = useState(false)
  // 작품 추가 요청은 로그인 창구다 — 비로그인 클릭은 이동 대신 안내로 끝난다.
  const inputRef = useRef<HTMLInputElement>(null)

  // URL이 외부에서 바뀔 때(뒤로가기·직접 진입·헤더 재검색)만 버퍼를 URL 값으로 동기화한다 —
  // 렌더 중 조정 패턴(react.dev). 디바운스 발행 직후에는 urlQ === buffer라 no-op이다.
  const [prevUrlQ, setPrevUrlQ] = useState(urlQ)
  if (urlQ !== prevUrlQ) {
    setPrevUrlQ(urlQ)
    setBuffer(urlQ)
  }

  // 디바운스 300ms 후 replace로 URL·queryKey만 갱신 — 글자 단위 히스토리를 만들지 않는다(SPEC #39).
  // IME 조합 중에는 요청도 URL 동기화도 발행하지 않는다(SPEC #54) — 조합 중간값의 호환 자모는
  // 서버 NFKC에서 확정적으로 0건이 되고 ?q=에 깨진 음절이 남는다.
  useEffect(() => {
    if (composing || buffer === urlQ) return
    const timer = setTimeout(() => {
      void navigate({
        // 빈 검색어면 q를 붙이지 않는다(SPEC #41).
        search: buffer === '' ? {} : { q: buffer },
        replace: true,
      })
    }, DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [buffer, urlQ, composing, navigate])

  // 헤더 검색 진입점 착지 시에만 검색 입력에 초점(SPEC #42) — 네비 진입은 state가 없어 초점 이동 없음(#43).
  const focusSearch = useRouterState({
    select: (state) => state.location.state.focusSearch,
  })
  useEffect(() => {
    if (focusSearch === true) inputRef.current?.focus()
  }, [focusSearch])

  const query = useQuery({
    ...animeListQueryOptions(lang, authScope, urlQ),
    // 검색어·인증 스코프가 바뀌는 동안 이전 결과 유지(CLS·깜빡임 방지). useSuspenseQuery는 이
    // 옵션을 무시한다(SPEC §3 — conventions.md의 useSuspenseQuery 기본에 대한 명시적 예외).
    placeholderData: keepPreviousData,
  })

  // 최종 순서는 서버가 정한다(강조 작품 → 가나다순, 준비 중 작품은 맨 뒤). 여기서 준비 중(`false`
  // 확정) 작품을 뒤로 보내는 것은 서버 순서와 결과가 같은 방어다 — 서버가 아직 그렇게 묶지 않는
  // 배포 구간에도 준비 중 작품이 앞에 서지 않는다. 같은 쪽 안에서는 서버 순서 그대로다(sort는 안정
  // 정렬). null·필드 부재는 진입을 막지 않는 것과 같은 이유로 앞쪽에 남는다(ARCH LD-12).
  const items =
    query.data &&
    [...query.data.items].sort(
      (a, b) =>
        Number(a.hasViewableGuide === false) -
        Number(b.hasViewableGuide === false),
    )
  const updating = query.isPlaceholderData && query.isFetching
  // 빈 상태 분기는 "그 데이터를 만든 키의 q" 기준(SPEC §2) — placeholder가 아니면 데이터의 키가
  // 곧 현재 키이므로 현재 확정 q로 가른다. placeholder 표시 중에는 빈 상태 안내를 억제한다(#55).
  const showEmptyState =
    items !== undefined && items.length === 0 && !query.isPlaceholderData
  const flushSearch = useTrackSearch(
    urlQ,
    items !== undefined && !query.isPlaceholderData ? items.length : null,
  )

  // 진입 액션 보류(SPEC-FDH-27-entry E-d): auth 미확정이거나, 로그인 확정인데 member 스코프
  // 응답이 아직 placeholder(익명 응답)인 동안은 판정값이 없다 — 판정 없이 라우팅하지 않는다(LD-7).
  const actionsPending =
    !isSessionResolved || (isMember && query.isPlaceholderData)

  /**
   * 판정값 해소 — 함수 하나로 저장처 분기를 흡수한다(ARCH §3 FE). 로그인 확정 = 응답 recentView ·
   * 비로그인 확정 = 로컬 어댑터의 최근 조회 축(landing이 아니다 — 진행도 폴백은 판정 기준이
   * 아니다, FR-4 · SD-7). 401 강등은 별도 코드가 없다 — refresh 실패로 스토어가 비로그인 전이하면
   * 이 함수가 자연히 로컬 경로를 탄다.
   */
  function resolveRecentView(card: AnimeCardData): EpisodeRef | null {
    if (isMember) {
      return card.recentView
        ? {
            season: card.recentView.seasonNumber,
            episode: card.recentView.episodeNumber,
          }
        : null
    }
    return readingHistoryAdapter.recentView(card.animeId)
  }

  /**
   * 진입 액션(FR-3 · E-f): '가이드 보기' = **항상 회차 선택 모달**이다 — 판정값(최근 조회)은
   * 직행이 아니라 모달의 초기 선택 문맥(`current`)이 된다(없으면 1화 하한). 확정은 모달 CTA가
   * 하고 반환 회차로 정규형 라우팅한다(`useOpenGuidePicker`).
   */
  function handleGuideEntry(card: AnimeCardData) {
    openGuidePicker({
      animeId: card.animeId,
      title: card.title,
      coverAssetUrl: card.coverAssetUrl,
      current: resolveRecentView(card),
      openFrom: 'anime_list',
    })
  }

  function handleClearSearch() {
    setBuffer('')
    void navigate({ search: {}, replace: true })
    inputRef.current?.focus()
  }

  /**
   * 작품 추가 요청 진입 — 제목 줄 버튼과 결과 없음 버튼이 함께 쓴다.
   *
   * 결과 없음에서 누르면 방금 찾던 이름을 싣는다. 로그인 여부를 보지 않는다 — 찾았는데 없다는
   * 순간에 있는 사람은 대개 처음 온 방문자이고, 그 자리에서 로그인을 요구하면 요청을 잃는다.
   */
  function handleRequestAnime(withQuery: boolean) {
    flushSearch()
    track('anime_request_click', {
      click_from: withQuery ? 'search_empty' : 'list_header',
    })
    const search: Record<string, string> = { category: 'anime-request' }
    if (withQuery) search.animeTitle = urlQ
    void navigate({
      to: '/support',
      search,
      state: { inquiryFromAnimeList: true },
    })
  }

  return (
    // 넓은 화면(xl)에서는 창 오른쪽 끝 자리에 지금 많이 보는 가이드가 선다(SPEC-FDH-401 §7). 목록은 오른쪽 안쪽
    // 여백을 걷어 셸이 비워 둔 순위 자리 바로 앞까지 쓴다 — 카드 그리드는 auto-fill이라 순위가 오른쪽으로 물러날수록
    // (창이 넓어 본문이 비켜서는 폭이 줄수록) 열 수가 저절로 는다.
    <div className="mx-auto max-w-360 px-4 py-8 lg:px-12 xl:pr-0">
      <section className="space-y-6">
        {/* 제목 줄의 요청 버튼은 결과 유무와 무관하게 늘 있다 — 찾다가 없을 때만 떠오르는 것이
          아니라 "여기서 요청할 수 있다"가 화면의 상시 사실이어야 한다. */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h1 className="text-primary font-heading text-2xl font-bold">
            {t('anime.page.title')}
          </h1>
          <button
            type="button"
            onClick={() => handleRequestAnime(false)}
            // 목록 갱신과 무관하다 — 기다릴 것은 로그인 여부 판정 하나다(그 전에는 안내가 갈린다).
            disabled={!isSessionResolved}
            className="border-border text-primary hover:bg-overlay-hover rounded-full border px-4 py-2 text-sm disabled:opacity-50"
          >
            {t('anime.request.cta')}
          </button>
        </div>

        <search>
          <span className="relative block w-full max-w-md">
            <input
              ref={inputRef}
              type="search"
              value={buffer}
              onChange={(event) => setBuffer(event.target.value)}
              onCompositionStart={() => setComposing(true)}
              onCompositionEnd={() => setComposing(false)}
              aria-label={t('anime.search.label')}
              placeholder={t('anime.search.placeholder')}
              className="border-border bg-surface text-primary placeholder:text-secondary w-full rounded-md border px-4 py-2 pr-10 text-base outline-none"
            />
            {/* 지우기는 입력칸 안이다 — 결과 없음 상자에 두면 그 상자가 사라진 뒤에는 지울 방법이
              화면에서 없어진다. */}
            {buffer !== '' && (
              <button
                type="button"
                aria-label={t('anime.search.clear')}
                onClick={handleClearSearch}
                className="text-secondary absolute top-1/2 right-2 flex size-6 -translate-y-1/2 items-center justify-center rounded-full"
              >
                ×
              </button>
            )}
          </span>
        </search>

        {/* 결과 개수·갱신 상태의 스크린리더 고지 — 서버 검색이라 결과가 입력과 비동기로 도착한다(NFR-2). */}
        <p aria-live="polite" role="status" className="sr-only">
          {updating
            ? t('anime.list.updating')
            : t('anime.list.count', { n: items?.length ?? 0 })}
        </p>

        {query.isError ? (
          <div className="border-border rounded-md border p-8 text-center">
            <p className="text-primary">{t('anime.list.error')}</p>
            <button
              type="button"
              onClick={() => void query.refetch()}
              className="border-border text-primary hover:bg-overlay-hover mt-3 rounded-md border px-4 py-2"
            >
              {t('anime.list.retry')}
            </button>
          </div>
        ) : items === undefined ? (
          // 첫 진입 로딩은 loader 프리페치가 덮어 사실상 나타나지 않는다 — 프리페치 실패 직후 재조회 구간 대비.
          <div
            role="status"
            aria-label={t('common.loading')}
            className="flex min-h-40 items-center justify-center"
          >
            <Spinner />
          </div>
        ) : showEmptyState ? (
          <div className="text-secondary p-8 text-center">
            {urlQ === '' ? (
              <p>{t('anime.list.empty')}</p>
            ) : (
              <div className="flex flex-col items-center gap-3">
                <p data-clarity-mask="true">
                  {t('anime.search.emptyWithQuery', { q: urlQ })}
                </p>
                <p>{t('anime.search.requestHint')}</p>
                <button
                  type="button"
                  onClick={() => handleRequestAnime(true)}
                  disabled={!isSessionResolved}
                  className="border-border text-primary hover:bg-overlay-hover rounded-md border px-4 py-2 disabled:opacity-50"
                >
                  {t('anime.search.requestCta')}
                </button>
              </div>
            )}
          </div>
        ) : (
          <div className="relative">
            {updating && (
              <div className="absolute top-0 right-0" aria-hidden>
                <Spinner />
              </div>
            )}
            {/* 열 수는 폭에서 파생(auto-fill) — STUB(FDH-27): 카드 최소 폭 잠정 160px · 회수조건: 디자인 목업 확정
              최소 폭은 160px과 「한 줄 절반」 중 작은 값이다 — 카드 높이가 폭에서 나오는(2:3) 포스터라 좁은
              휴대폰에서 1열이 되면 한 장이 화면을 다 덮는다. 넓은 화면은 160px 그대로다. */}
            <ul className="grid list-none grid-cols-[repeat(auto-fill,minmax(min(10rem,calc(50%_-_0.5rem)),1fr))] gap-4 p-0">
              {items.map((anime) => (
                <li key={anime.animeId}>
                  <AnimeCard
                    anime={anime}
                    action={
                      // 볼 수 있는 가이드가 없다고 확정된 작품만 막는다 — null·필드 부재는 평소대로 연다(ARCH LD-12).
                      anime.hasViewableGuide === false
                        ? {
                            kind: 'requestGuide',
                            isRequested: guideRequests.requestedIds.has(
                              anime.animeId,
                            ),
                            disabled: actionsPending || guideRequests.isLoading,
                            isBusy: guideRequests.pendingIds.has(anime.animeId),
                            onToggle: () =>
                              guideRequests.submit(
                                anime.animeId,
                                anime.title,
                                guideRequests.requestedIds.has(anime.animeId)
                                  ? 'cancel'
                                  : 'request',
                              ),
                          }
                        : {
                            kind: 'viewGuide',
                            disabled: actionsPending,
                            onClick: () => handleGuideEntry(anime),
                          }
                    }
                  />
                </li>
              ))}
            </ul>
          </div>
        )}

        {/* 가이드 요청 실패 알림 — 한 번에 하나, 새 실패가 오면 교체된다. */}
        <Snackbar
          message={guideRequests.snackbar}
          onDismiss={guideRequests.dismissSnackbar}
        />
      </section>
      <TrendingRanking variant="column" openFrom="trending_list" />
    </div>
  )
}
