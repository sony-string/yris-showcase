import { useCallback, useRef, useState } from 'react'
import {
  createFileRoute,
  Outlet,
  useNavigate,
  useRouterState,
} from '@tanstack/react-router'
import { useInfiniteQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import {
  lobbyRoomsInfiniteQueryOptions,
  type LobbySort,
  type LobbyVisibility,
} from '@/api/cowatch-rooms'
import { NotifySignupForm } from '@/components/NotifySignupForm'
import { CowatchTextScope } from '@/components/cowatch/CowatchTextScope'
import { ScheduleModal } from '@/components/cowatch/schedule/ScheduleModal'
import {
  LobbyActionsContext,
  useCowatchActions,
} from '@/lib/cowatch-lobby-actions'
import { useAuthStore } from '@/stores/auth-store'
import { isCowatchEnabled } from '@/lib/cowatch-launch'
import { isSupportedBrowser } from '@/lib/cowatch-extension'
import {
  hasLobbyConditions,
  lobbySearchSchema,
  toLobbyFilters,
  type LobbySearch,
} from './-cowatch-lobby-search'
import {
  CowatchLobbyAnimeSelect,
  CowatchLobbySortSelect,
} from './-CowatchLobbyFilters'
import { CowatchLobbyList } from './-CowatchLobbyList'
import { CowatchLobbySearch } from './-CowatchLobbySearch'
import { CowatchLobbyTabs } from './-CowatchLobbyTabs'
import { CowatchCreateSlot } from './-CowatchCreateSlot'
import { CowatchWeekStrip } from './-cowatch-week-strip/CowatchWeekStrip'
import { CowatchScheduleWatch } from './-CowatchScheduleWatch'
import { useDocumentHead } from '@/hooks/use-document-head'

/**
 * `/cowatch` — 공개 스위치가 켜져 있으면 같이보기 로비, 꺼져 있으면 준비중 페이지다.
 *
 * 로비는 비회원에게도 열린다 — 로그인 창 없이 둘러보고, 방에는 비회원으로도 참여한다. 조건(방
 * 종류·작품·검색어·정렬)의 원천은 주소 쿼리이고, 방 주소 모달은 아래 `<Outlet />`에 얹혀 로비를
 * 다시 마운트하지 않는다.
 */
export const Route = createFileRoute('/cowatch')({
  validateSearch: lobbySearchSchema,
  loaderDeps: ({ search }) => toLobbyFilters(search),
  // 기다리지 않고 발사만 한다 — 첫 진입 로딩은 라우터 스피너가 아니라 목록 스켈레톤이 맡는다.
  // 미리 요청은 오류를 삼키므로 loader는 throw하지 않는다.
  loader: ({ context, deps }) => {
    if (!isCowatchEnabled()) return
    void context.queryClient.prefetchInfiniteQuery(
      lobbyRoomsInfiniteQueryOptions(deps),
    )
  },
  component: CowatchRoute,
})

function CowatchRoute() {
  const { t } = useTranslation()
  // 방 주소 모달이 로비 위에 떠 있으면 그 모달이 문서 머리를 쥔다.
  const isLobbyOnly = useRouterState({
    select: (state) => state.location.pathname === '/cowatch',
  })
  useDocumentHead(
    isLobbyOnly
      ? {
          title: t('meta.cowatch.title'),
          description: t('meta.cowatch.description'),
          isIndexable: isCowatchEnabled(),
        }
      : null,
  )
  if (!isCowatchEnabled()) {
    return <CowatchComingSoonPage />
  }
  return (
    <CowatchTextScope>
      <CowatchLobby />
      <CowatchCreateOutlet />
      <CowatchScheduleOutlet />
      <CowatchScheduleWatch />
      <Outlet />
    </CowatchTextScope>
  )
}

/** 만들기 모달 자리 — 방 주소 모달이 떠 있지 않은 로비에서 `create=1`일 때만. */
function CowatchCreateOutlet() {
  const { create } = Route.useSearch()
  const isLobbyOnly = useRouterState({
    select: (state) => state.location.pathname === '/cowatch',
  })
  return create === 1 && isLobbyOnly ? <CowatchCreateSlot /> : null
}

/** 편성표 모달 자리 — 방 주소 모달이 떠 있지 않은 로비에서 `schedule=1`일 때만. 비회원도 본다. */
function CowatchScheduleOutlet() {
  const { schedule } = Route.useSearch()
  const isLobbyOnly = useRouterState({
    select: (state) => state.location.pathname === '/cowatch',
  })
  return schedule === 1 && isLobbyOnly ? <ScheduleModal /> : null
}

/** 로비 조회 옵션이 받는 자리표시 함수 타입 — 옵션 팩토리의 타입에서 그대로 꺼낸다. */
type LobbyPlaceholder = Extract<
  NonNullable<
    ReturnType<typeof lobbyRoomsInfiniteQueryOptions>['placeholderData']
  >,
  (...args: never[]) => unknown
>

const TAB_LABEL_KEYS = {
  all: 'cowatch.lobby.tab.all',
  public: 'cowatch.lobby.tab.public',
  private: 'cowatch.lobby.tab.private',
} as const

function CowatchLobby() {
  const { t } = useTranslation()
  const search = Route.useSearch()
  const navigate = useNavigate({ from: Route.fullPath })
  const listHeadRef = useRef<HTMLDivElement>(null)
  const searchInputRef = useRef<HTMLInputElement>(null)

  const isChatOnly = !isSupportedBrowser()
  const filters = toLobbyFilters(search)
  const { visibility, cowatchTitleId, sort } = filters
  const options = lobbyRoomsInfiniteQueryOptions(filters)

  // 검색어만 바뀌었으면 이전 결과를 두고(검색 진행 표시), 탭·작품·정렬이 바뀌었으면 스켈레톤이다.
  // 조건이 바뀌면 함수도 바뀌어야 한다 — 참조가 같으면 TanStack이 직전 자리표시를 다시 쓴다.
  const placeholderData = useCallback<LobbyPlaceholder>(
    (previous, previousQuery) => {
      const previousFilters = previousQuery?.queryKey[2]
      const isSameExceptTitle =
        previousFilters !== undefined &&
        previousFilters.visibility === visibility &&
        previousFilters.cowatchTitleId === cowatchTitleId &&
        previousFilters.sort === sort
      return isSameExceptTitle ? previous : undefined
    },
    [visibility, cowatchTitleId, sort],
  )
  const query = useInfiniteQuery({ ...options, placeholderData })

  // 로비가 뜨면 확장을 미리 확인해 둔다 — 카드의 「참여하기」가 클릭 순간 기다리지 않게. 세션이 확정되기
  // 전에는 하지 않는다(만들기 모달 주소로 들어와 세션을 기다리는 동안 확인이 먼저 나가지 않게).
  const isSessionResolved = useAuthStore((state) => state.isSessionResolved)
  const actions = useCowatchActions('lobby', isSessionResolved)

  // 작품 후보는 받는 동안 직전 후보를 그대로 보인다 — 탭을 바꿔 첫 페이지를 기다리는 사이에도
  // 선택 목록이 비지 않게(렌더 중 조정).
  const currentFacets = query.data?.pages[0]?.facets
  const [shownFacets, setShownFacets] = useState(currentFacets)
  if (currentFacets !== undefined && currentFacets !== shownFacets) {
    setShownFacets(currentFacets)
  }

  const handleTitleCommit = useCallback(
    (title: string | undefined) => {
      void navigate({
        search: (prev) => ({ ...prev, title }),
        replace: true,
        resetScroll: false,
      })
    },
    [navigate],
  )

  /** 탭·작품·정렬 — 히스토리를 더하고, 목록 머리가 화면 위로 지나가 있으면 그때만 목록 머리로 올린다. */
  function changeCondition(update: (prev: LobbySearch) => LobbySearch) {
    void navigate({ search: update, resetScroll: false })
    const head = listHeadRef.current
    if (head !== null && head.getBoundingClientRect().top < 0) {
      head.scrollIntoView({ block: 'start' })
    }
  }

  function handleVisibilityChange(next: LobbyVisibility | undefined) {
    changeCondition((prev) => ({ ...prev, visibility: next }))
  }

  function handleAnimeChange(next: number | undefined) {
    changeCondition((prev) => ({ ...prev, cowatchTitleId: next }))
  }

  function handleSortChange(next: LobbySort) {
    // 기본 정렬은 주소에 적지 않는다.
    changeCondition((prev) => ({
      ...prev,
      sort: next === 'viewer_count_desc' ? undefined : next,
    }))
  }

  /** 검색 결과 없음 화면의 「검색 지우기」 — 검색어만 빼고 입력칸으로 포커스를 옮긴다. */
  function handleSearchClear() {
    handleTitleCommit(undefined)
    searchInputRef.current?.focus()
  }

  function handleConditionsReset() {
    void navigate({
      search: (prev) => ({ sort: prev.sort }),
      resetScroll: false,
    })
  }

  return (
    // 로비 바탕은 메인·가이드 목록과 같은 셸 기본 흰 면이라 회색을 신청하지 않는다(`data-page` 없음). 카드·입력칸은
    // 제 테두리로 구분된다. 폭·좌우 여백도 셸 것을 쓴다.
    <LobbyActionsContext value={actions}>
      <section
        aria-labelledby="cowatch-lobby-title"
        className="flex flex-col gap-6"
      >
        {/* 확장을 쓸 수 없는 PC 브라우저(사파리·파이어폭스)는 넓은 폭에서도 채팅으로만 참여한다 — 설명 줄의
            「PC 크롬에서 쓸 수 있어요」 대신 이 띠를 둔다(SPEC-FDH-344-chat-web, 시안 PcEntry). */}
        {isChatOnly && (
          <p className="border-border bg-surface text-primary hidden rounded-md border px-4 py-3 text-sm md:block">
            {t('cowatch.lobby.otherBrowserNotice')}
          </p>
        )}
        <div className="flex flex-col gap-1.5">
          {/* 지원 서비스 칩은 제목 밖에 둔다 — 영역 이름(aria-labelledby)은 「같이보기」만 읽힌다. 모바일에서도 보인다. */}
          <div className="flex items-center gap-2">
            <h1
              id="cowatch-lobby-title"
              className="text-primary font-heading text-2xl font-bold"
            >
              {t('cowatch.lobby.title')}
            </h1>
            <span className="border-border bg-surface text-secondary rounded-full border px-2 py-0.5 text-sm font-medium">
              {t('cowatch.lobby.supportedOtt')}
            </span>
          </div>
          {!isChatOnly && (
            <p className="text-secondary hidden text-base font-medium md:block">
              {t('cowatch.lobby.description')}
            </p>
          )}
        </div>
        {/* 이번 주 편성 띠 — 제목 줄 아래·탭 위. 편성표를 받지 못하면 아무것도 그리지 않는다. */}
        <CowatchWeekStrip />
        <CowatchLobbyTabs
          ref={listHeadRef}
          visibility={visibility}
          onVisibilityChange={handleVisibilityChange}
        />
        <div className="flex flex-wrap items-center gap-3">
          <CowatchLobbySearch
            urlTitle={search.title}
            isSearching={query.isPlaceholderData && query.isFetching}
            onTitleCommit={handleTitleCommit}
            inputRef={searchInputRef}
          />
          <CowatchLobbyAnimeSelect
            cowatchTitleId={cowatchTitleId}
            facets={currentFacets ?? shownFacets}
            onAnimeChange={handleAnimeChange}
          />
          <div className="md:ml-auto">
            <CowatchLobbySortSelect
              sort={sort}
              onSortChange={handleSortChange}
            />
          </div>
        </div>
        <CowatchLobbyList
          query={query}
          queryKey={options.queryKey}
          panelLabel={t(TAB_LABEL_KEYS[visibility ?? 'all'])}
          hasConditions={hasLobbyConditions(search)}
          urlTitle={search.title}
          onConditionsReset={handleConditionsReset}
          onSearchClear={handleSearchClear}
        />
      </section>
    </LobbyActionsContext>
  )
}

/**
 * 같이보기 준비중 페이지 — 공개 스위치가 꺼진 배포에서 보인다.
 *
 * 예고 안내 + 알림 신청 CTA가 전부다 — 방·매칭·채팅·참여자 수 같은 실기능 표면은 의도적으로
 * 없다. CTA는 배너와 같은 공용 인라인 폼이다. 공개 때 이 페이지와 폼·알림 신청 경로를 함께 걷는다.
 */
function CowatchComingSoonPage() {
  const { t } = useTranslation()

  return (
    <section
      aria-labelledby="cowatch-page-title"
      className="mx-auto flex w-full max-w-2xl flex-col items-center gap-6 py-16 text-center"
    >
      <h1 id="cowatch-page-title" className="text-primary text-4xl">
        {t('cowatch.page.title')}
      </h1>
      <p className="text-secondary">
        {t('cowatch.page.description1')}
        <br />
        {t('cowatch.page.description2')}
      </p>

      <NotifySignupForm />
    </section>
  )
}
