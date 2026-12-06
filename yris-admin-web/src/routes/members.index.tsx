import { useEffect, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  Banner,
  InternationalizationProvider,
  Pagination,
} from '@astryxdesign/core'
import { memberPageQueryOptions } from '@/api/members'
import { AreaError } from '@/components/AreaError'
import {
  MEMBER_SEARCH_DEFAULTS,
  useMemberSearchStore,
} from '@/stores/member-search-store'
import type { MemberSearchBy } from '@/schemas/members'
import { MemberSearch } from './-members/MemberSearch'
import { MemberTable } from './-members/MemberTable'
import {
  MEMBER_MESSAGES,
  classifyLoadError,
  countText,
  rangeText,
} from './-members/messages'
import { BUTTON, CARD } from './-members/ui'

/** Astryx 기본 문구가 영어라 이 화면에서 쓰는 조작 이름만 한국어로 덮는다(문의 목록 선례). */
const PAGINATION_MESSAGES = {
  ko: {
    '@astryx.pagination.label': '회원 목록 페이지',
    '@astryx.pagination.previous': '이전 페이지',
    '@astryx.pagination.next': '다음 페이지',
    '@astryx.pagination.goToPage': '{page, number}페이지',
  },
}

/**
 * 회원 목록 — 검색 · 표 · 쪽 나누기(SPEC-FDH-294-admin-fe §2 목록·검색).
 *
 * 검색 조건은 주소에 없다(LD-7) — `validateSearch`·로더를 두지 않고 메모리 스토어만 본다.
 * 그래서 조회 실패도 로더가 아니라 이 화면 안에서 다시 시도한다(`AreaError`).
 */
export const Route = createFileRoute('/members/')({
  component: MembersPage,
})

function MembersPage() {
  const by = useMemberSearchStore((state) => state.by)
  const q = useMemberSearchStore((state) => state.q)
  const page = useMemberSearchStore((state) => state.page)
  const submit = useMemberSearchStore((state) => state.submit)
  const setPage = useMemberSearchStore((state) => state.setPage)
  const reset = useMemberSearchStore((state) => state.reset)

  // 되돌림 배너는 이 화면의 지역 상태다 — 목록을 떠났다 오면 사라진다(§3.1).
  const [isResetNoticeShown, setIsResetNoticeShown] = useState(false)

  const list = useQuery(memberPageQueryOptions({ by, q, page }))
  const failure = list.isError ? classifyLoadError(list.error, 'list') : null
  const isDefaultCondition =
    by === MEMBER_SEARCH_DEFAULTS.by &&
    q === MEMBER_SEARCH_DEFAULTS.q &&
    page === MEMBER_SEARCH_DEFAULTS.page
  // 기본 조건마저 거절되면 되돌릴 곳이 없다 — 그때는 일반 실패로 보인다.
  const shouldRevert = failure?.kind === 'reset' && !isDefaultCondition

  /**
   * 서버가 조건을 거절했다 — 통째로 풀어 다시 받는다. 어느 값이 문제인지 가려내지 않는 것은 그
   * 판정이 서버 쪽에 있기 때문이다(문의 목록 선례).
   *
   * 배너는 이 화면 상태라 렌더 중에 세우고(렌더 중 조정), 스토어는 바깥 상태라 effect에서 되돌린다.
   */
  if (shouldRevert && !isResetNoticeShown) setIsResetNoticeShown(true)
  useEffect(() => {
    if (shouldRevert) reset()
  }, [shouldRevert, reset])

  // 지금 조건의 응답(이전 행 대역이 아닌 것)이 마지막 쪽 뒤면 마지막 쪽으로 되돌린다.
  const settled = list.data !== undefined && !list.isPlaceholderData
  const lastPage = list.data
    ? Math.max(
        1,
        Math.ceil(list.data.response.totalCount / list.data.response.size),
      )
    : 1
  const isOutOfRange = settled && list.data.request.page > lastPage
  useEffect(() => {
    if (isOutOfRange) setPage(lastPage)
  }, [isOutOfRange, lastPage, setPage])

  function handleSubmit(nextBy: MemberSearchBy, nextQ: string) {
    setIsResetNoticeShown(false)
    submit(nextBy, nextQ)
  }

  function handleReset() {
    setIsResetNoticeShown(false)
    reset()
  }

  const shown = list.data
  const isSearching = shown !== undefined && shown.request.q !== ''

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-col gap-[7px]">
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-primary text-[26px] leading-[34px] font-bold">
            {MEMBER_MESSAGES.listTitle}
          </h1>
          {shown !== undefined && !list.isError && (
            <CountChip isEmpty={shown.response.totalCount === 0}>
              {countText(shown.response.totalCount, isSearching)}
            </CountChip>
          )}
        </div>
        <p className="text-secondary text-[13px]">
          {MEMBER_MESSAGES.listSubtitle}
        </p>
      </header>

      {isResetNoticeShown && (
        <Banner status="error" title={MEMBER_MESSAGES.resetBanner} />
      )}

      <MemberSearch
        by={by}
        q={q}
        onSubmit={handleSubmit}
        onClear={handleReset}
      />

      {/* 표는 흰 면 위에 올린다 — 회색 바닥과 흰 면이 갈려야 표의 좌우 끝이 읽힌다. */}
      <div className={`${CARD} overflow-hidden`}>
        {failure !== null && !shouldRevert ? (
          <AreaError
            area={MEMBER_MESSAGES.listArea}
            message={
              failure.kind === 'retry'
                ? failure.message
                : MEMBER_MESSAGES.listFailed
            }
            onRetry={() => void list.refetch()}
          />
        ) : shown === undefined ||
          shouldRevert ||
          // 마지막 쪽 뒤로 와서 되돌리는 중이다 — 빈 쪽을 「없음」으로 보이지 않는다.
          (shown.response.items.length === 0 &&
            shown.response.totalCount > 0) ? (
          <p className="text-secondary py-16 text-center text-[13px]">
            {MEMBER_MESSAGES.loading}
          </p>
        ) : shown.response.totalCount === 0 ? (
          isSearching ? (
            <div
              role="status"
              className="flex flex-col items-center gap-4 py-16 text-center"
            >
              <p className="text-primary text-[16px] font-bold">
                {MEMBER_MESSAGES.emptySearch}
              </p>
              <button
                type="button"
                className={BUTTON.outline}
                onClick={handleReset}
              >
                {MEMBER_MESSAGES.searchReset}
              </button>
            </div>
          ) : (
            <p
              role="status"
              className="text-primary py-16 text-center text-[16px] font-bold"
            >
              {MEMBER_MESSAGES.emptyAll}
            </p>
          )
        ) : (
          <>
            <MemberTable rows={shown.response.items} />
            <div className="border-border bg-muted/40 flex flex-wrap items-center justify-between gap-4 border-t px-5 py-2.5">
              <p className="text-secondary text-[11px]">
                {rangeText(
                  shown.response.page,
                  shown.response.size,
                  shown.response.items.length,
                  shown.response.totalCount,
                )}
              </p>
              <InternationalizationProvider
                locale="ko"
                overrides={PAGINATION_MESSAGES}
              >
                <Pagination
                  page={shown.response.page}
                  onChange={setPage}
                  totalItems={shown.response.totalCount}
                  pageSize={shown.response.size}
                />
              </InternationalizationProvider>
            </div>
          </>
        )}
      </div>
    </section>
  )
}

/** 머리 건수 칩 — 0건이면 회색으로 가라앉힌다(시안 1E). */
function CountChip({
  isEmpty,
  children,
}: {
  isEmpty: boolean
  children: string
}) {
  return (
    <span
      className={`inline-flex items-center rounded-full px-3 py-2 text-[11px] leading-none font-bold whitespace-nowrap ${
        isEmpty
          ? 'bg-border text-secondary'
          : 'bg-brand-coral-tint text-flag-text'
      }`}
    >
      {children}
    </span>
  )
}
