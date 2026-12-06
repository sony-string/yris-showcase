import { useState } from 'react'
import { Link, createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { cowatchBotListQueryOptions } from '@/api/cowatch-bots'
import { AreaError } from '@/components/AreaError'
import type { CowatchBotList, CowatchBotSummary } from '@/schemas/cowatch-bots'
import { BotTable } from './-cowatch-bots/BotTable'
import { RunDialog } from './-cowatch-bots/RunDialog'
import { eventTime } from './-cowatch-bots/display'
import {
  BOT_MESSAGES,
  botServerStartedText,
  countChipText,
  receivedText,
  toolbarText,
} from './-cowatch-bots/messages'
import { useBotCommands } from './-cowatch-bots/use-bot-commands'
import { useNow } from './-cowatch-bots/use-now'
import { BUTTON, Banner, CountChip, PageHeading } from './-cowatch-titles/ui'

/**
 * 봇 방 목록(SPEC-FDH-307-admin-fe §2 목록·실행·중지, 시안 307.1A·1B·5A).
 *
 * 20초마다 목록을 다시 받는다(`DASHBOARD_POLL_INTERVAL_MS`). 순서는 감독이 준 추가한 순서 그대로다.
 * 운영 중인 봇의 위치와 받은 시각 줄은 그 사이 1초마다 다시 그린다(§3.3).
 */
export const Route = createFileRoute('/cowatch/bots/')({
  component: BotListPage,
})

function BotListPage() {
  const list = useQuery(cowatchBotListQueryOptions())
  const commands = useBotCommands()
  const [runTarget, setRunTarget] = useState<CowatchBotSummary | null>(null)
  const now = useNow(true)

  const data = list.data
  const reachable = data?.botServer.reachable ?? true
  const items = data?.items ?? []
  const isEmpty = data !== undefined && reachable && items.length === 0

  function refresh() {
    void list.refetch()
  }

  return (
    <section className="flex flex-col gap-5">
      <PageHeading
        title={BOT_MESSAGES.listTitle}
        description={BOT_MESSAGES.listDescription}
        aside={
          data !== undefined &&
          reachable && (
            <CountChip>
              {countChipText(items.length, data.runningCount)}
            </CountChip>
          )
        }
      />

      {data === undefined ? (
        list.isError ? (
          <div className="bg-surface rounded-[12px] px-6 py-6">
            <AreaError
              area="봇 목록"
              message={BOT_MESSAGES.listLoadFailed}
              onRetry={refresh}
            />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {BOT_MESSAGES.loading}
          </p>
        )
      ) : (
        <>
          {list.isError && (
            <Banner
              tone="warn"
              title={BOT_MESSAGES.refetchFailed}
              role="status"
            />
          )}
          {!reachable ? (
            <Unreachable onRefresh={refresh} />
          ) : isEmpty ? (
            <EmptyCard data={data} />
          ) : (
            <>
              {commands.notice !== null && (
                <Banner
                  tone={commands.notice.tone}
                  title={commands.notice.title}
                  role="alert"
                >
                  {commands.notice.body}
                </Banner>
              )}
              <Toolbar
                data={data}
                receivedSeconds={Math.max(
                  0,
                  Math.floor((now - list.dataUpdatedAt) / 1000),
                )}
                onRefresh={refresh}
              />
              <Banner tone="info" title={BOT_MESSAGES.countNoticeTitle}>
                {BOT_MESSAGES.countNoticeBody}
              </Banner>
              <BotTable
                bots={items}
                now={now}
                isStopping={commands.isStopping}
                onRun={(bot) => {
                  commands.setNotice(null)
                  setRunTarget(bot)
                }}
                onStop={(bot) => void commands.stop(bot)}
              />
            </>
          )}
        </>
      )}

      {runTarget !== null && (
        <RunDialog
          bot={runTarget}
          onClose={(notice) => {
            setRunTarget(null)
            if (notice) commands.setNotice({ tone: 'error', ...notice })
          }}
        />
      )}
    </section>
  )
}

function Unreachable({ onRefresh }: { onRefresh: () => void }) {
  return (
    <div
      role="status"
      className="bg-surface flex flex-col items-start gap-3 rounded-[14px] px-6 py-6"
    >
      <p className="text-primary text-[14px] font-bold">
        {BOT_MESSAGES.unreachable}
      </p>
      <button type="button" className={BUTTON.outline} onClick={onRefresh}>
        {BOT_MESSAGES.refresh}
      </button>
    </div>
  )
}

function serverStarted(data: CowatchBotList): string | null {
  const startedAt = data.botServer.startedAt
  return startedAt === null ? null : botServerStartedText(eventTime(startedAt))
}

function Toolbar({
  data,
  receivedSeconds,
  onRefresh,
}: {
  data: CowatchBotList
  receivedSeconds: number
  onRefresh: () => void
}) {
  const started = serverStarted(data)
  return (
    <div className="bg-surface flex flex-wrap items-center justify-between gap-4 rounded-[14px] px-5 py-4">
      <p className="text-primary text-[12px] font-bold">
        {toolbarText(data.items.length, data.runningCount)}
      </p>
      <div className="flex flex-wrap items-center gap-3">
        {started !== null && (
          <span className="text-secondary text-[11px]">{started}</span>
        )}
        <span className="text-secondary/70 text-[11px]">
          {receivedText(receivedSeconds)}
        </span>
        <button type="button" className={BUTTON.outline} onClick={onRefresh}>
          {BOT_MESSAGES.refresh}
        </button>
        <Link to="/cowatch/bots/new" className={BUTTON.dark}>
          {BOT_MESSAGES.addBot}
        </Link>
      </div>
    </div>
  )
}

function EmptyCard({ data }: { data: CowatchBotList }) {
  const started = serverStarted(data)
  return (
    <div className="bg-surface flex flex-col items-center gap-3 rounded-[14px] px-8 py-16 text-center">
      <svg
        aria-hidden
        viewBox="0 0 24 24"
        className="text-brand-coral size-9"
        fill="none"
        stroke="currentColor"
        strokeWidth={1.8}
        strokeLinecap="round"
      >
        <circle cx="12" cy="12" r="9" />
        <path d="M12 7v5l3 2" />
      </svg>
      <h2 className="text-primary text-[18px] font-bold">
        {BOT_MESSAGES.emptyTitle}
      </h2>
      <div className="flex max-w-[560px] flex-col gap-1">
        {BOT_MESSAGES.emptyBody.map((line) => (
          <p key={line} className="text-secondary text-[12px]">
            {line}
          </p>
        ))}
      </div>
      <Link to="/cowatch/bots/new" className={`${BUTTON.dark} mt-2`}>
        {BOT_MESSAGES.addBot}
      </Link>
      <p className="text-secondary/70 text-[11px]">{BOT_MESSAGES.emptyHint}</p>
      {started !== null && (
        <p className="text-secondary/70 text-[11px]">{started}</p>
      )}
    </div>
  )
}
