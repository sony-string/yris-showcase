import { useId } from 'react'
import { useQuery } from '@tanstack/react-query'
import { createFileRoute } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { eventListQueryOptions } from '@/api/event-list'
import { InlineFailure } from '@/components/InlineFailure'
import { useDocumentHead } from '@/hooks/use-document-head'
import { EventListCard } from './-event-list/EventListCard'

/**
 * `/event` — 이벤트 목록(GitHub #179 · Figma 5590:76 · 5591:141). 어드민 「편성 › 이벤트 목록」이 고른 사진 배너를
 * 저장한 순서대로 카드로 보인다. 머리줄·바닥줄이 있는 평범한 화면이라 `EVENT_PAGE_PATHS`(`-event/events.ts`)에
 * 넣지 않는다. 헤더 「이벤트」 칸의 N 배지와 같은 조회라 함께 떠도 요청은 한 번이다.
 */
export const Route = createFileRoute('/event/')({
  loader: ({ context }) => {
    // 기다리지 않는다 — 제목이 먼저 서고 카드 자리는 스켈레톤이 지킨다. 미리 요청은 오류를 삼킨다.
    void context.queryClient.prefetchQuery(eventListQueryOptions())
  },
  component: EventListPage,
})

function EventListPage() {
  const { t } = useTranslation()
  const titleId = useId()
  useDocumentHead({
    title: t('meta.eventList.title'),
    description: t('meta.eventList.description'),
    isIndexable: true,
  })

  return (
    <div data-page="event-list" className="flex flex-col gap-6 md:gap-8">
      <div className="flex flex-col gap-1.5">
        <h1
          id={titleId}
          className="font-heading text-primary text-xl font-bold md:text-2xl"
        >
          {t('eventList.title')}
        </h1>
        <p className="text-secondary text-sm">{t('eventList.lead')}</p>
      </div>
      <EventListBody labelId={titleId} />
    </div>
  )
}

/**
 * 카드 목록 — 받은 목록이 있으면 그린다(뒤에서 다시 받다 실패해도 그대로 둔다). 처음 받기가 실패하면 그 자리에
 * 다시 시도를 두고, 다시 받는 동안과 처음 받는 동안은 스켈레톤이다. 빈 목록이면 안내 한 줄이다.
 */
function EventListBody({ labelId }: { labelId: string }) {
  const { t } = useTranslation()
  const query = useQuery(eventListQueryOptions())
  const items = query.data?.items

  if (items === undefined) {
    if (query.isError && !query.isFetching) {
      return (
        <InlineFailure
          message={t('eventList.loadError')}
          retryLabel={t('common.retry')}
          onRetry={() => void query.refetch()}
        />
      )
    }
    return <EventListSkeleton />
  }
  if (items.length === 0) {
    return <p className="text-secondary text-base">{t('eventList.empty')}</p>
  }

  return (
    <ul
      aria-labelledby={labelId}
      className="grid grid-cols-1 gap-4 md:grid-cols-2 md:gap-6"
    >
      {items.map((item, index) => (
        <li key={item.bannerId}>
          <EventListCard item={item} position={index + 1} />
        </li>
      ))}
    </ul>
  )
}

/** 카드 두 장 크기의 자리 — 사진 비율(좁으면 4:3 · 넓으면 5:2)과 문구 세 줄. */
function EventListSkeleton() {
  const { t } = useTranslation()

  return (
    <div
      role="status"
      aria-label={t('eventList.loading')}
      className="grid grid-cols-1 gap-4 md:grid-cols-2 md:gap-6"
    >
      {[0, 1].map((key) => (
        <div
          key={key}
          className="border-border flex flex-col overflow-hidden rounded-md border"
        >
          <div className="bg-border aspect-4/3 w-full md:aspect-5/2" />
          <div className="flex flex-col gap-2 p-4 md:p-5">
            <div className="bg-border h-6 w-2/3 rounded-sm" />
            <div className="bg-border h-4 w-full rounded-sm" />
            <div className="bg-border h-4 w-1/3 rounded-sm" />
          </div>
        </div>
      ))}
    </div>
  )
}
