import type { ReactNode } from 'react'
import { createFileRoute, redirect } from '@tanstack/react-router'
import { useInfiniteQuery } from '@tanstack/react-query'
import type {
  InfiniteData,
  UseInfiniteQueryResult,
} from '@tanstack/react-query'
import { Skeleton } from '@astryxdesign/core'
import {
  chatbotConversationsQueryOptions,
  chatbotTurnsQueryOptions,
} from '@/api/chatbot'
import type { ChatbotListFilter } from '@/api/chatbot'
import { AreaError } from '@/components/AreaError'
import { ApiError } from '@/lib/fetch-client'
import { ChatbotFilterBar } from './-chatbot/ChatbotFilterBar'
import { ConversationTable } from './-chatbot/ConversationTable'
import { normalizePeriod } from './-chatbot/period'
import { chatbotSearchSchema, isFullUuid } from './-chatbot/search-schema'
import type { ChatbotSearch } from './-chatbot/search-schema'
import { TurnTable } from './-chatbot/TurnTable'
import { CARD, MESSAGES, OUTLINE_BUTTON } from './-chatbot/ui'

/**
 * 챗봇 기록 — 턴·대화 탭, 필터 띠, 기간, 목록(SPEC-FDH-356-admin-web §2).
 *
 * 탭·필터·기간은 전부 주소에 있다 — 뒤로 가기와 주소 공유가 그대로 되살린다. 기간이 없거나 덜 찬
 * 주소는 들어오기 전에 지금 기준으로 고쳐 바꿔 쓴다(뒤로 가기 기록을 늘리지 않는다).
 */
export const Route = createFileRoute('/chatbot/')({
  validateSearch: chatbotSearchSchema,
  beforeLoad: ({ search }) => {
    const period = normalizePeriod(search, Date.now())
    if (period !== null) {
      throw redirect({
        to: '/chatbot',
        search: { ...search, ...period },
        replace: true,
      })
    }
  },
  component: ChatbotPage,
})

const TABS = [
  { value: 'turns', label: '턴' },
  { value: 'conversations', label: '대화' },
] as const

function ChatbotPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const tab = search.tab ?? 'turns'

  function change(next: Partial<ChatbotSearch>) {
    void navigate({ search: (prev) => ({ ...prev, ...next }) })
  }

  const filter: ChatbotListFilter = {
    animeId: search.animeId,
    ownerId: search.ownerId,
    result: search.result,
    from: search.from,
    to: search.to,
  }
  // 식별번호 일부만 넣으면 묻지 않고 0건이다 — 서버는 400으로 거절하는 값이다(PRD US-1-4).
  const isOwnerPartial =
    search.ownerId !== undefined && !isFullUuid(search.ownerId)
  // 필터·탭이 바뀌면 목록을 새로 세운다 — 펼친 행이 모두 접힌다(SPEC §5).
  const listKey = JSON.stringify(search)

  return (
    <section className="flex flex-col gap-5">
      <h1 className="text-primary text-[26px] leading-[34px] font-bold">
        {MESSAGES.title}
      </h1>

      <ChatbotFilterBar search={search} onChange={change} />

      <div
        role="tablist"
        aria-label="챗봇 기록 보기"
        className="border-border flex border-b"
      >
        {TABS.map((item) => {
          const isActive = item.value === tab
          return (
            <button
              key={item.value}
              type="button"
              role="tab"
              aria-selected={isActive}
              onClick={() => change({ tab: item.value })}
              className={`-mb-px border-b-2 px-3.5 py-2.5 text-[14px] ${
                isActive
                  ? 'border-brand-coral text-primary font-bold'
                  : 'text-secondary border-transparent'
              }`}
            >
              {item.label}
            </button>
          )
        })}
      </div>

      {tab === 'turns' ? (
        <TurnList key={listKey} filter={filter} isDisabled={isOwnerPartial} />
      ) : (
        <ConversationList
          key={listKey}
          filter={filter}
          isDisabled={isOwnerPartial}
        />
      )}
    </section>
  )
}

function TurnList({
  filter,
  isDisabled,
}: {
  filter: ChatbotListFilter
  isDisabled: boolean
}) {
  const query = useInfiniteQuery({
    ...chatbotTurnsQueryOptions(filter),
    enabled: !isDisabled,
  })
  return (
    <ListFrame
      query={query}
      isDisabled={isDisabled}
      area="턴 목록"
      emptyText={MESSAGES.turnsEmpty}
      caption="최신순 · 50개씩"
      renderTable={(rows) => <TurnTable rows={rows} />}
    />
  )
}

function ConversationList({
  filter,
  isDisabled,
}: {
  filter: ChatbotListFilter
  isDisabled: boolean
}) {
  const query = useInfiniteQuery({
    ...chatbotConversationsQueryOptions(filter),
    enabled: !isDisabled,
  })
  return (
    <ListFrame
      query={query}
      isDisabled={isDisabled}
      area="대화 목록"
      emptyText={MESSAGES.conversationsEmpty}
      caption="마지막 턴 최신순 · 50개씩"
      renderTable={(rows) => <ConversationTable rows={rows} />}
    />
  )
}

interface ListFrameProps<Row> {
  query: UseInfiniteQueryResult<InfiniteData<{ items: Row[] }>>
  /** 요청을 보내지 않은 목록 — 빈 결과로 보인다. */
  isDisabled: boolean
  area: string
  emptyText: string
  caption: string
  renderTable: (rows: Row[]) => ReactNode
}

/**
 * 목록 한 칸의 상태 — 받는 중 스켈레톤 · 실패 · 빈 결과 · 표와 「더 보기」(SPEC §3 상태별 문구).
 * 「더 보기」 실패는 받아 둔 행을 그대로 두고 표 아래에 보인다.
 */
function ListFrame<Row>({
  query,
  isDisabled,
  area,
  emptyText,
  caption,
  renderTable,
}: ListFrameProps<Row>) {
  if (query.isError && !query.isFetchNextPageError) {
    return (
      <div className={CARD}>
        <ListError
          area={area}
          error={query.error}
          onRetry={() => void query.refetch()}
        />
      </div>
    )
  }

  if (!isDisabled && query.data === undefined) {
    return (
      <div className={`${CARD} flex flex-col gap-2 p-4`} aria-busy>
        {Array.from({ length: 5 }, (_, index) => (
          <Skeleton key={index} height={44} radius={2} />
        ))}
      </div>
    )
  }

  const rows = query.data?.pages.flatMap((page) => page.items) ?? []
  return (
    <div className={`${CARD} overflow-hidden`}>
      {renderTable(rows)}
      {rows.length === 0 ? (
        <p
          role="status"
          className="text-secondary border-border border-t px-4 py-3.5 text-[13px]"
        >
          {emptyText}
        </p>
      ) : query.isFetchNextPageError ? (
        <div className="border-border border-t">
          <ListError
            area={`${area} 더 보기`}
            error={query.error}
            onRetry={() => void query.fetchNextPage()}
          />
        </div>
      ) : (
        query.hasNextPage && (
          <div className="border-border flex items-center justify-center gap-2.5 border-t py-3">
            <button
              type="button"
              disabled={query.isFetchingNextPage}
              onClick={() => void query.fetchNextPage()}
              className={OUTLINE_BUTTON}
            >
              {MESSAGES.loadMore}
            </button>
            <span className="text-secondary text-[12px]">{caption}</span>
          </div>
        )
      )}
    </div>
  )
}

/**
 * 실패 문구 — 503은 챗봇 DB 문구, 400은 같은 조건이면 같은 답이라 다시 시도가 없다, 그 밖은 기본 문면.
 */
function ListError({
  area,
  error,
  onRetry,
}: {
  area: string
  error: Error | null
  onRetry: () => void
}) {
  const type = error instanceof ApiError ? error.type : null
  return (
    <AreaError
      area={area}
      message={
        type === 'chatbot-unavailable' ? MESSAGES.unavailable : undefined
      }
      onRetry={type === 'invalid-query' ? undefined : onRetry}
    />
  )
}
