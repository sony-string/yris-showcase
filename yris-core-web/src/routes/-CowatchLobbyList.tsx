import { useRef } from 'react'
import type { QueryKey } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Divider } from '@astryxdesign/core/Divider'
import { InlineFailure } from '@/components/InlineFailure'
import { CowatchLobbyCard } from './-CowatchLobbyCard'
import { CowatchLobbyEmpty } from './-CowatchLobbyEmpty'
import { TitleShelfBlock } from './-CowatchTitleShelf'
import { LobbyCardSkeletons } from './-LobbyCardSkeletons'
import {
  useLobbyInfiniteScroll,
  type LobbyQuery,
} from './-use-lobby-infinite-scroll'

interface CowatchLobbyListProps {
  query: LobbyQuery
  queryKey: QueryKey
  /** 목록 영역의 이름 — 지금 고른 방 종류 탭 이름이다. */
  panelLabel: string
  hasConditions: boolean
  urlTitle: string | undefined
  onConditionsReset: () => void
  /** 검색 결과 없음 화면의 「검색 지우기」 — 포커스는 부른 쪽이 검색 입력칸으로 옮긴다. */
  onSearchClear: () => void
}

/**
 * 로비 방 목록 — 첫 페이지/다음 페이지 상태·빈 상태·목록 끝 작품 칸·포커스. 무한 스크롤은
 * {@link useLobbyInfiniteScroll}이 맡는다.
 *
 * 누르면 사라지는 버튼(다시 시도·조건 초기화) 뒤 포커스를 body로 떨어뜨리지 않고 목록 영역으로 옮긴다.
 */
export function CowatchLobbyList({
  query,
  queryKey,
  panelLabel,
  hasConditions,
  urlTitle,
  onConditionsReset,
  onSearchClear,
}: CowatchLobbyListProps) {
  const { t } = useTranslation()
  const regionRef = useRef<HTMLElement>(null)
  const {
    rooms,
    setSentinel,
    loadNextPage,
    showNextPageFailure,
    showSlowSkeleton,
  } = useLobbyInfiniteScroll(query, queryKey)
  const pages = query.data?.pages

  function focusList() {
    regionRef.current?.focus()
  }

  function handleFirstPageRetry() {
    void query.refetch()
    focusList()
  }

  function handleNextPageRetry() {
    void loadNextPage()
    focusList()
  }

  function handleConditionsReset() {
    onConditionsReset()
    focusList()
  }

  const lastPage = pages?.at(-1)
  const sentinelElement = <div ref={setSentinel} aria-hidden />
  const nextPageFailure = (
    <div className="border-border flex flex-wrap items-center justify-between gap-3 rounded-md border p-4">
      <p className="text-primary">{t('cowatch.lobby.moreError')}</p>
      <Button label={t('cowatch.lobby.retry')} onClick={handleNextPageRetry} />
    </div>
  )
  // 검색어만 바뀌어 이전 결과를 자리표시로 보이는 동안에는 이어 받기·끝 줄을 두지 않는다 — 다음
  // 페이지 여부가 새 조건 기준이라 이전 결과에 맞지 않는다.
  const isShowingCurrentResult = !query.isPlaceholderData

  function countText(): string {
    if (pages === undefined) {
      return query.isError ? '' : t('cowatch.lobby.loading')
    }
    const total = lastPage?.total ?? 0
    return urlTitle === undefined
      ? t('cowatch.lobby.count', { count: total })
      : t('cowatch.lobby.searchCount', { count: total })
  }

  function renderContent() {
    if (pages === undefined && query.isError) {
      return (
        <InlineFailure
          message={t('cowatch.lobby.error')}
          retryLabel={t('cowatch.lobby.retry')}
          onRetry={handleFirstPageRetry}
        />
      )
    }
    if (pages === undefined) {
      return <LobbyCardSkeletons variant="page" />
    }
    if (rooms.length === 0 && query.hasNextPage) {
      // 0개인데 다음 커서가 있으면 끝이 아니다 — 스켈레톤을 두고 감시 요소로 다음 페이지를 받는다.
      // 그 다음 페이지가 실패하면 스켈레톤에 갇히지 않게 실패 줄로 바꾼다.
      return showNextPageFailure ? (
        nextPageFailure
      ) : (
        <>
          <LobbyCardSkeletons variant="page" />
          {sentinelElement}
        </>
      )
    }
    if (rooms.length === 0) {
      return query.isPlaceholderData ? null : (
        <CowatchLobbyEmpty
          hasConditions={hasConditions}
          urlTitle={urlTitle}
          onConditionsReset={handleConditionsReset}
          onSearchClear={onSearchClear}
        />
      )
    }
    return (
      <>
        <ul className="grid list-none grid-cols-1 gap-5 p-0 md:grid-cols-2 lg:grid-cols-4">
          {rooms.map((room) => (
            <li key={room.roomId}>
              <CowatchLobbyCard room={room} />
            </li>
          ))}
        </ul>
        {showSlowSkeleton && <LobbyCardSkeletons variant="row" />}
        {showNextPageFailure && nextPageFailure}
        {isShowingCurrentResult && !query.hasNextPage && (
          <p className="text-secondary text-center text-sm">
            {t('cowatch.lobby.end')}
          </p>
        )}
        {isShowingCurrentResult && !query.hasNextPage && !hasConditions && (
          // 조건 없이 방 목록을 끝까지 받았으면 끝 줄 아래 구분선 뒤에 작품 칸을 붙인다. 작품 목록은 이때
          // 처음 받고, 못 받았거나 0개면 구분선까지 아무것도 그리지 않는다.
          <TitleShelfBlock fallback={null}>
            <div className="pt-4">
              <Divider />
            </div>
          </TitleShelfBlock>
        )}
        {isShowingCurrentResult &&
          query.hasNextPage &&
          !showNextPageFailure && (
            <>
              {sentinelElement}
              <p className="text-secondary text-center text-sm">
                {t('cowatch.lobby.scrollHint')}
              </p>
            </>
          )}
      </>
    )
  }

  return (
    // Astryx TabList는 탭 역할이 아니라 이동 버튼 묶음이라 짝 없는 tabpanel을 두지 않는다 — 고른
    // 탭 이름을 단 영역으로 둔다.
    <section
      ref={regionRef}
      aria-label={panelLabel}
      tabIndex={-1}
      className="flex flex-col gap-6 outline-none"
    >
      <div className="flex items-center gap-2">
        {/* 좁은 폭에서는 방 수만 둔다(모바일 시안에 LIVE 태그가 없다). */}
        <span
          aria-hidden
          className="border-border bg-surface text-primary hidden items-center gap-1 rounded-full border px-2 py-0.5 text-sm font-bold md:flex"
        >
          <span className="bg-brand-coral size-1.5 rounded-full" />
          {t('cowatch.room.live')}
        </span>
        {/* 알림 영역은 늘 두고 문구만 바꾼다 — 영역이 문구와 함께 생기면 스크린리더가 읽지 않는 경우가 많다. */}
        <p role="status" className="text-secondary text-base font-medium">
          {countText()}
        </p>
      </div>
      {renderContent()}
    </section>
  )
}
