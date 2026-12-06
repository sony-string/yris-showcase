import { AreaError } from '@/components/AreaError'
import type { CowatchBotEvent } from '@/schemas/cowatch-bots'
import { CowatchPagination } from '../-cowatch-titles/CowatchPagination'
import { TABLE, TableCard } from '../-cowatch-titles/ui'
import { eventText, eventTime } from './display'
import { BOT_MESSAGES } from './messages'

/** 최근 기록 한 쪽의 줄 수. */
export const BOT_EVENT_PAGE_SIZE = 20

/** 받은 기록 수로 마지막 쪽 번호. */
export function lastEventPage(count: number): number {
  return Math.max(1, Math.ceil(count / BOT_EVENT_PAGE_SIZE))
}

const TONE_CLASS = {
  plain: 'text-primary',
  gray: 'text-secondary',
  orange: 'text-orange-vivid',
  red: 'text-red-vivid',
} as const

/**
 * 최근 기록 표(307.4A 왼쪽 아래, §2 최근 기록) — 받은 순서(최신순)대로 한 건을 한 줄로 그리고 20줄씩
 * 화면에서 쪽을 나눈다. 이어진 기록을 한 줄로 합치지 않는다.
 */
export function BotEventTable({
  page,
  events,
  isError,
  onRetry,
  onPage,
}: {
  page: number
  /** 받은 기록 — 아직 못 받았으면 undefined. */
  events: CowatchBotEvent[] | undefined
  isError: boolean
  onRetry: () => void
  onPage: (page: number) => void
}) {
  const columns = BOT_MESSAGES.eventColumns
  const from = (page - 1) * BOT_EVENT_PAGE_SIZE
  const rows = events?.slice(from, from + BOT_EVENT_PAGE_SIZE) ?? []

  return (
    <TableCard
      label={BOT_MESSAGES.eventsTitle}
      head={
        <div className="flex w-full items-center justify-between">
          <h2 className="text-primary text-[13px] font-bold">
            {BOT_MESSAGES.eventsTitle}
          </h2>
          <span className="text-secondary/70 text-[10px]">
            {BOT_MESSAGES.eventsAside}
          </span>
        </div>
      }
    >
      {events === undefined ? (
        isError ? (
          <AreaError
            area={BOT_MESSAGES.eventsTitle}
            message={BOT_MESSAGES.eventsLoadFailed}
            onRetry={onRetry}
          />
        ) : (
          <p className="text-secondary px-4 py-6 text-[12px]">
            {BOT_MESSAGES.loading}
          </p>
        )
      ) : events.length === 0 ? (
        <p className="text-secondary px-4 py-6 text-[12px]">
          {BOT_MESSAGES.eventsEmpty}
        </p>
      ) : (
        <>
          <table className={TABLE.table} aria-label={BOT_MESSAGES.eventsTitle}>
            <thead>
              <tr className={TABLE.headRow}>
                <th scope="col" className={TABLE.th}>
                  {columns.at}
                </th>
                <th scope="col" className={TABLE.th}>
                  {columns.kind}
                </th>
                <th scope="col" className={TABLE.th}>
                  {columns.body}
                </th>
              </tr>
            </thead>
            <tbody>
              {rows.map((event) => {
                const text = eventText(event)
                return (
                  <tr key={event.seq} className={TABLE.row}>
                    <td className={`${TABLE.td} whitespace-nowrap`}>
                      {eventTime(event.occurredAt)}
                    </td>
                    <td
                      className={`${TABLE.td} font-bold ${TONE_CLASS[text.tone]}`}
                      data-tone={text.tone}
                    >
                      {text.kind}
                    </td>
                    <td className={TABLE.td}>{text.body}</td>
                  </tr>
                )
              })}
            </tbody>
          </table>
          {events.length > BOT_EVENT_PAGE_SIZE && (
            <div className="border-border border-t px-4 py-3">
              <CowatchPagination
                label={BOT_MESSAGES.eventsTitle}
                page={page}
                totalCount={events.length}
                onChange={onPage}
              />
            </div>
          )}
        </>
      )}
    </TableCard>
  )
}
