import { useState } from 'react'
import { Link, createFileRoute, notFound } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  cowatchBotEventsQueryOptions,
  cowatchBotQueryOptions,
} from '@/api/cowatch-bots'
import { AreaError } from '@/components/AreaError'
import { providerLabel } from '@/lib/cowatch-links'
import { isBotServerUnreachable } from '@/schemas/cowatch-bots'
import type { CowatchBotDetail, CowatchBotEvent } from '@/schemas/cowatch-bots'
import { BotEventTable, lastEventPage } from './-cowatch-bots/BotEventTable'
import {
  BotNotFound,
  BotServerUnreachable,
} from './-cowatch-bots/BotPageStates'
import {
  AccountCard,
  CurrentRoomCard,
  EndReasonBanner,
  StatusCard,
  WaitNoticeCard,
} from './-cowatch-bots/BotStatusCards'
import { RunDialog } from './-cowatch-bots/RunDialog'
import { BOT_ID_PATTERN, isBotNotFound } from './-cowatch-bots/bot-id'
import {
  accountName,
  commandOf,
  endReasonOf,
  minutesSince,
  rangeText,
  statusPill,
  titleName,
} from './-cowatch-bots/display'
import { BOT_MESSAGES, staleReportText } from './-cowatch-bots/messages'
import { isReportStale } from './-cowatch-bots/progress'
import { useBotCommands } from './-cowatch-bots/use-bot-commands'
import { useNow } from './-cowatch-bots/use-now'
import { BUTTON, Banner, Pill } from './-cowatch-titles/ui'

/**
 * 봇 상세(SPEC-FDH-307-admin-fe §2 상세·최근 기록·지우기, 시안 307.4A·4B·5A).
 *
 * 상세와 기록을 20초마다 다시 받는다(404면 멈춤). 운영 중·연결됨이면 위치를 1초마다 외삽한다(§3.3).
 * 오른쪽 열은 상태 → 대기 안내 채팅 → 봇 계정 순이다.
 */
export const Route = createFileRoute('/cowatch/bots/$botId')({
  beforeLoad: ({ params }) => {
    if (!BOT_ID_PATTERN.test(params.botId)) throw notFound()
  },
  component: BotDetailRoute,
})

function BotDetailRoute() {
  const { botId } = Route.useParams()
  // 다른 봇으로 바로 옮겨 가도 창·쪽·안내가 따라오지 않게 봇마다 새로 세운다.
  return <BotDetailPage key={botId} botId={botId} />
}

function BotDetailPage({ botId }: { botId: string }) {
  const detail = useQuery(cowatchBotQueryOptions(botId))
  const events = useQuery(cowatchBotEventsQueryOptions(botId))
  const now = useNow(true)

  function refresh() {
    void detail.refetch()
    void events.refetch()
  }

  if (isBotNotFound(detail.error)) return <BotNotFound />

  const data = detail.data
  if (data === undefined) {
    return detail.isError ? (
      <AreaError
        area="봇 정보"
        message={BOT_MESSAGES.detailLoadFailed}
        onRetry={() => void detail.refetch()}
      />
    ) : (
      <p className="text-secondary py-16 text-center text-[13px]">
        {BOT_MESSAGES.loading}
      </p>
    )
  }
  if (isBotServerUnreachable(data)) {
    return <BotServerUnreachable onRefresh={refresh} />
  }

  return (
    <BotDetailBody
      bot={data}
      now={now}
      // 기록은 첫 조회 실패면 그 카드만 영역 오류, 다시 받기 실패면 같은 배너(§3.7 조회 실패 표).
      refetchFailed={
        detail.isError || (events.isError && events.data !== undefined)
      }
      events={events.data?.items}
      eventsFailed={events.isError}
      onRetryEvents={() => void events.refetch()}
      onRefresh={refresh}
    />
  )
}

function BotDetailBody({
  bot,
  now,
  refetchFailed,
  events,
  eventsFailed,
  onRetryEvents,
  onRefresh,
}: {
  bot: CowatchBotDetail
  now: number
  refetchFailed: boolean
  events: CowatchBotEvent[] | undefined
  eventsFailed: boolean
  onRetryEvents: () => void
  onRefresh: () => void
}) {
  const commands = useBotCommands()
  const [isRunOpen, setIsRunOpen] = useState(false)
  const [page, setPage] = useState(1)

  // 다시 받은 기록이 줄어 지금 쪽이 마지막 쪽보다 뒤면 마지막 쪽으로 바꾼다.
  const lastPage = lastEventPage(events?.length ?? 0)
  if (events !== undefined && page > lastPage) setPage(lastPage)

  const name = accountName(bot.account)
  const run = bot.run
  const pill = statusPill(run.status)
  const command = commandOf(run.status)
  const isOff = run.status === 'OFF'
  const end = endReasonOf(run.endReason)
  const stale = isReportStale(run, now)

  function openRun() {
    commands.setNotice(null)
    setIsRunOpen(true)
  }

  return (
    <section className="flex flex-col gap-5">
      <nav aria-label="경로" className="text-secondary text-[11px]">
        <Link to="/cowatch/bots" className="hover:underline">
          {BOT_MESSAGES.listTitle}
        </Link>
        <span aria-hidden> › </span>
        <span className="text-primary font-bold">{name}</span>
      </nav>

      <div className="flex flex-wrap items-start justify-between gap-6">
        <div className="flex min-w-0 flex-col gap-[7px]">
          <div className="flex flex-wrap items-center gap-2.5">
            <h1 className="text-primary text-[26px] leading-[34px] font-bold">
              {name}
            </h1>
            {bot.account.nickname !== null &&
              bot.account.nicknameCode !== null && (
                <span className="text-secondary/70 text-[16px]">
                  #{bot.account.nicknameCode}
                </span>
              )}
            <Pill tone={pill.tone}>{pill.label}</Pill>
            {isOff && <Pill tone={end.tone}>{end.line}</Pill>}
          </div>
          <p className="text-secondary text-[13px]">
            {`${titleName(bot.title)} ${rangeText(bot.range)} · ${providerLabel(bot.settings.provider)} · ${bot.playableCount}화 · ${
              bot.settings.reopenAfterFinal
                ? BOT_MESSAGES.reopenOnText
                : BOT_MESSAGES.reopenOffText
            }`}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button type="button" className={BUTTON.outline} onClick={onRefresh}>
            {BOT_MESSAGES.refresh}
          </button>
          <Link
            to="/cowatch/bots/$botId/settings"
            params={{ botId: bot.botId }}
            className={BUTTON.outline}
          >
            {BOT_MESSAGES.changeSettings}
          </Link>
          {command === 'stop' && (
            <button
              type="button"
              className={`${BUTTON.outline} border-red-vivid text-red-vivid`}
              disabled={commands.isStopping(bot.botId)}
              onClick={() => void commands.stop(bot)}
            >
              {BOT_MESSAGES.stop}
            </button>
          )}
          {command === 'run' && (
            <button type="button" className={BUTTON.dark} onClick={openRun}>
              {BOT_MESSAGES.run}
            </button>
          )}
        </div>
      </div>

      {refetchFailed && (
        <Banner tone="warn" title={BOT_MESSAGES.refetchFailed} role="status" />
      )}
      {isOff && <EndReasonBanner bot={bot} onRun={openRun} />}
      {stale && run.lastReportAt !== null && (
        <Banner
          tone="warn"
          title={staleReportText(minutesSince(run.lastReportAt, now))}
          role="status"
        />
      )}
      {run.pendingConfigVersion !== null && (
        <p className="bg-blue-subtle text-blue-vivid rounded-[10px] px-4 py-3 text-[11px]">
          {BOT_MESSAGES.pendingConfig}
        </p>
      )}
      {commands.notice !== null && (
        <Banner
          tone={commands.notice.tone}
          title={commands.notice.title}
          role="alert"
        >
          {commands.notice.body}
        </Banner>
      )}

      <div className="grid grid-cols-[minmax(0,1fr)_340px] items-start gap-5">
        <div className="flex flex-col gap-5">
          <CurrentRoomCard bot={bot} now={now} />
          <BotEventTable
            page={Math.min(page, lastPage)}
            events={events}
            isError={eventsFailed}
            onRetry={onRetryEvents}
            onPage={setPage}
          />
        </div>
        <div className="flex flex-col gap-5">
          <StatusCard bot={bot} events={events ?? []} now={now} />
          <WaitNoticeCard bot={bot} />
          <AccountCard
            bot={bot}
            isDeleting={commands.isDeleting}
            onDelete={() => void commands.remove(bot)}
          />
        </div>
      </div>

      {isRunOpen && (
        <RunDialog
          bot={bot}
          onClose={(notice) => {
            setIsRunOpen(false)
            if (notice) commands.setNotice({ tone: 'error', ...notice })
          }}
        />
      )}
    </section>
  )
}
