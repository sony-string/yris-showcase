import type { ReactNode } from 'react'
import type { CowatchBotDetail, CowatchBotEvent } from '@/schemas/cowatch-bots'
import { BUTTON, Banner, Pill } from '../-cowatch-titles/ui'
import {
  accountWithCode,
  disconnectsToday,
  endReasonBannerTone,
  endReasonOf,
  episodeCode,
  episodeWithTitle,
  eventTime,
  relativeTime,
  shortRoomId,
  waitNoticeTimingText,
} from './display'
import {
  BOT_MESSAGES,
  disconnectsTodayText,
  endBannerTitle,
  finalEpisodeRemainingText,
  lastReportText,
  nextEpisodeRemainingText,
  roomMetaText,
  roundSubText,
  runTimeText,
} from './messages'
import { formatRemaining, shownPosition } from './progress'
import { formatClock } from './summary'

/**
 * 봇 상세 카드(SPEC-FDH-307-admin-fe §3.5 상세 표, 시안 307.4A·4B) — 지금 방·상태·봇 계정·대기 안내
 * 카드와 종료 사유 배너.
 *
 * 계약에 없는 값(로그인 갱신 시각·실행한 어드민·멈춘 회차·닫힌 방 추정)은 그리지 않는다(10-21 택일 5).
 */

function Card({
  title,
  aside,
  children,
}: {
  title: string
  aside?: ReactNode
  children: ReactNode
}) {
  return (
    <section
      aria-label={title}
      className="bg-surface flex flex-col gap-3 rounded-[14px] px-6 py-5"
    >
      <div className="flex items-start justify-between gap-3">
        <h2 className="text-secondary text-[11px] font-bold">{title}</h2>
        {aside}
      </div>
      {children}
    </section>
  )
}

/** 「로비에서 보기 ↗」 — 사용자 웹 주소가 비면 링크를 그리지 않는다. */
function lobbyUrl(): string | null {
  const base = import.meta.env.VITE_WEB_BASE_URL
  if (typeof base !== 'string' || base === '') return null
  return `${base.replace(/\/$/, '')}/cowatch`
}

function isRunningStatus(status: string) {
  return status === 'RUNNING' || status === 'OPENING'
}

/** 종료 사유 배너 — `OFF`일 때 머리 아래, 오른쪽 「실행」. */
export function EndReasonBanner({
  bot,
  onRun,
}: {
  bot: CowatchBotDetail
  onRun: () => void
}) {
  const reason = endReasonOf(bot.run.endReason)
  return (
    <Banner
      tone={endReasonBannerTone(reason)}
      title={endBannerTitle(reason.known ? reason.name : null)}
      role="status"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        {reason.body !== null && (
          <p className="min-w-0 flex-1">{reason.body}</p>
        )}
        <button type="button" className={BUTTON.smallDark} onClick={onRun}>
          {BOT_MESSAGES.run}
        </button>
      </div>
    </Banner>
  )
}

/** 「지금 방」 카드 — 방·지금 회차·진행 바(307.4A 왼쪽 위). */
export function CurrentRoomCard({
  bot,
  now,
}: {
  bot: CowatchBotDetail
  now: number
}) {
  const run = bot.run
  const progress = run.status === 'RUNNING' ? run.progress : null
  const lobby = lobbyUrl()

  if (run.status === 'OPENING') {
    return (
      <Card title={BOT_MESSAGES.currentRoom}>
        <p className="text-primary text-[16px] font-bold">
          {BOT_MESSAGES.opening}
        </p>
      </Card>
    )
  }

  if (progress === null) {
    return (
      <Card title={BOT_MESSAGES.currentRoom}>
        <p className="text-primary text-[18px] font-bold">
          {BOT_MESSAGES.noRoom}
        </p>
        {run.status === 'OFF' && (
          <p className="text-secondary text-[11px]">{BOT_MESSAGES.noRoomOff}</p>
        )}
        <div className="border-border flex flex-col gap-2 border-t pt-3">
          <p className="text-secondary text-[11px] font-bold">
            {BOT_MESSAGES.currentEpisode}
          </p>
          <p className="text-primary text-[14px] font-bold">—</p>
        </div>
      </Card>
    )
  }

  const position = shownPosition(run, progress, now)
  const remaining = formatRemaining(position.remainingMs)

  return (
    <Card
      title={BOT_MESSAGES.currentRoom}
      aside={
        lobby !== null && (
          <a
            href={lobby}
            target="_blank"
            rel="noreferrer"
            className={BUTTON.small}
          >
            {BOT_MESSAGES.lobbyLink}
          </a>
        )
      }
    >
      <p className="text-primary text-[18px] font-bold">{progress.roomTitle}</p>
      <p className="text-secondary/70 text-[10px]">
        {roomMetaText(
          eventTime(progress.roomOpenedAt),
          shortRoomId(progress.roomId),
        )}
      </p>
      <div className="border-border flex flex-col gap-2 border-t pt-3">
        <p className="text-secondary text-[11px] font-bold">
          {BOT_MESSAGES.currentEpisode}
        </p>
        <p className="text-primary text-[14px] font-bold">
          {episodeWithTitle(progress.episode)}
        </p>
        <div
          role="progressbar"
          aria-label="회차 진행"
          aria-valuemin={0}
          aria-valuemax={100}
          aria-valuenow={Math.round(position.ratio * 100)}
          className="bg-muted h-[6px] w-full overflow-hidden rounded-full"
        >
          <div
            className="bg-brand-coral h-full rounded-full"
            style={{ width: `${position.ratio * 100}%` }}
          />
        </div>
        <div className="flex items-center justify-between text-[11px]">
          <span className="text-primary font-bold">
            {`${formatClock(position.shownMs / 1000)} / ${formatClock(position.lengthMs / 1000)}`}
          </span>
          <span className="text-secondary">
            {progress.nextEpisode === null
              ? finalEpisodeRemainingText(remaining)
              : nextEpisodeRemainingText(
                  episodeCode(progress.nextEpisode),
                  remaining,
                )}
          </span>
        </div>
      </div>
    </Card>
  )
}

function StatusRow({
  label,
  value,
  sub,
}: {
  label: string
  value: ReactNode
  sub?: string
}) {
  return (
    <div className="flex items-start justify-between gap-3">
      <dt className="text-secondary text-[12px]">{label}</dt>
      <dd className="flex flex-col items-end gap-0.5">
        <span className="text-primary text-[12px] font-bold">{value}</span>
        {sub !== undefined && (
          <span className="text-secondary/70 text-[10px]">{sub}</span>
        )}
      </dd>
    </div>
  )
}

function connectionPill(connection: string) {
  if (connection === 'CONNECTED') {
    return <Pill tone="green">{BOT_MESSAGES.connected}</Pill>
  }
  if (connection === 'RECONNECTING') {
    return <Pill tone="orange">{BOT_MESSAGES.reconnecting}</Pill>
  }
  return <Pill tone="gray">{BOT_MESSAGES.unknown}</Pill>
}

/** 「상태」 카드 — 시청 인원·한 바퀴 진행·로그인 또는 종료 사유·연결(307.4A·4B 오른쪽 위). */
export function StatusCard({
  bot,
  events,
  now,
}: {
  bot: CowatchBotDetail
  events: CowatchBotEvent[]
  now: number
}) {
  const rows = BOT_MESSAGES.statusRows
  const run = bot.run
  const isOff = run.status === 'OFF'
  const progress = isOff ? null : run.progress
  const lastReport =
    run.lastReportAt === null
      ? null
      : lastReportText(relativeTime(run.lastReportAt, now))

  const end = endReasonOf(run.endReason)

  return (
    <Card title={BOT_MESSAGES.statusCard}>
      <dl className="flex flex-col gap-3">
        <StatusRow
          label={rows.viewers}
          value={progress === null ? '—' : `${progress.viewerCount}명`}
          sub={progress === null ? undefined : BOT_MESSAGES.includesBot}
        />
        <StatusRow
          label={rows.round}
          value={
            progress === null
              ? '—'
              : `${progress.roundIndex} / ${progress.roundTotal}화`
          }
          sub={
            progress === null
              ? undefined
              : roundSubText(eventTime(progress.roomOpenedAt))
          }
        />
        {isOff ? (
          <StatusRow
            label={rows.endReason}
            value={<Pill tone={end.tone}>{end.line}</Pill>}
            sub={run.endedAt === null ? undefined : eventTime(run.endedAt)}
          />
        ) : (
          <StatusRow
            label={rows.login}
            value={<Pill tone="green">{BOT_MESSAGES.loginOk}</Pill>}
          />
        )}
        {isOff ? (
          <StatusRow
            label={rows.connection}
            value={<Pill tone="gray">{BOT_MESSAGES.ended}</Pill>}
            sub={lastReport ?? undefined}
          />
        ) : (
          <StatusRow
            label={rows.connection}
            value={
              progress === null ? '—' : connectionPill(progress.connection)
            }
            sub={[
              lastReport,
              disconnectsTodayText(disconnectsToday(events, now)),
            ]
              .filter((part) => part !== null)
              .join(' · ')}
          />
        )}
      </dl>
    </Card>
  )
}

function NoticeLine({ label, text }: { label: string; text: string }) {
  const isEmpty = text.trim() === ''
  return (
    <div className="flex min-w-0 flex-col gap-0.5">
      <dt className="text-secondary text-[10px]">{label}</dt>
      <dd
        title={isEmpty ? undefined : text}
        className={
          isEmpty
            ? 'text-secondary/70 text-[12px]'
            : 'text-primary truncate text-[12px]'
        }
      >
        {isEmpty ? BOT_MESSAGES.noticeNotSent : text}
      </dd>
    </div>
  )
}

/** 「대기 안내 채팅」 카드 — 보내는 때와 두 문구(한 줄 말줄임). 빈 문구는 회색 「보내지 않음」. */
export function WaitNoticeCard({ bot }: { bot: CowatchBotDetail }) {
  const notice = bot.settings.waitNotice
  return (
    <Card title={BOT_MESSAGES.waitNoticeTitle}>
      <dl className="flex flex-col gap-2.5">
        <div className="flex items-center justify-between gap-3">
          <dt className="text-secondary text-[10px]">
            {BOT_MESSAGES.waitNoticeWhen}
          </dt>
          <dd className="text-primary text-[12px] font-bold">
            {waitNoticeTimingText(
              notice.leadSec,
              notice.nextEpisodeText,
              notice.finalEpisodeText,
            )}
          </dd>
        </div>
        <NoticeLine
          label={BOT_MESSAGES.waitNoticeNext}
          text={notice.nextEpisodeText}
        />
        <NoticeLine
          label={BOT_MESSAGES.waitNoticeFinal}
          text={notice.finalEpisodeText}
        />
      </dl>
    </Card>
  )
}

/** 「봇 계정」 카드 — 이름·실행 시각·지우기(307.4A 오른쪽 아래). 지우기는 꺼진 봇만. */
export function AccountCard({
  bot,
  isDeleting,
  onDelete,
}: {
  bot: CowatchBotDetail
  isDeleting: boolean
  onDelete: () => void
}) {
  const isOff = bot.run.status === 'OFF'
  const startedAt = bot.run.startedAt
  return (
    <Card title={BOT_MESSAGES.accountCard}>
      <p className="text-primary text-[13px] font-bold">
        {accountWithCode(bot.account)}
      </p>
      {startedAt !== null && (
        <p className="text-secondary/70 text-[10px]">
          {runTimeText(isRunningStatus(bot.run.status), eventTime(startedAt))}
        </p>
      )}
      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          className={BUTTON.small}
          disabled={!isOff || isDeleting}
          onClick={onDelete}
        >
          {BOT_MESSAGES.deleteBot}
        </button>
      </div>
      <p className="text-secondary/70 text-[10px]">
        {isOff ? BOT_MESSAGES.deleteHelpOff : BOT_MESSAGES.deleteHelpRunning}
      </p>
    </Card>
  )
}
