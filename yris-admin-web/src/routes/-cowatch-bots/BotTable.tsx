import { Link } from '@tanstack/react-router'
import type { CowatchBotSummary } from '@/schemas/cowatch-bots'
import { BUTTON, Pill, TABLE, TableCard } from '../-cowatch-titles/ui'
import {
  accountName,
  commandOf,
  endReasonOf,
  episodeCode,
  rangeText,
  relativeTime,
  statusPill,
  titleName,
} from './display'
import { BOT_MESSAGES } from './messages'
import { formatRemaining, isReportStale, shownPosition } from './progress'
import { formatClock } from './summary'

interface BotTableProps {
  bots: CowatchBotSummary[]
  now: number
  /** 중지 요청 중인 봇 — 그 봇의 「중지」만 잠근다. */
  isStopping: (botId: string) => boolean
  onRun: (bot: CowatchBotSummary) => void
  onStop: (bot: CowatchBotSummary) => void
}

const COLUMNS = BOT_MESSAGES.columns

/** 봇 방 목록 표(307.1B) — 받은 순서(추가한 순서) 그대로 그린다. 화면은 다시 정렬하지 않는다. */
export function BotTable({
  bots,
  now,
  isStopping,
  onRun,
  onStop,
}: BotTableProps) {
  return (
    <TableCard label="봇 목록" foot={BOT_MESSAGES.listFoot}>
      <table className={TABLE.table} aria-label="봇 목록">
        <thead>
          <tr className={TABLE.headRow}>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.bot}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.title}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.roomTitle}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.status}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.position}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.viewers}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.lastReport}
            </th>
            <th scope="col" className={TABLE.th}>
              {COLUMNS.run}
            </th>
            <th scope="col" className={TABLE.th}>
              <span className="sr-only">{COLUMNS.manage}</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {bots.map((bot) => (
            <BotRow
              key={bot.botId}
              bot={bot}
              now={now}
              isStopping={isStopping(bot.botId)}
              onRun={onRun}
              onStop={onStop}
            />
          ))}
        </tbody>
      </table>
    </TableCard>
  )
}

const LINE_TONE = { gray: 'text-secondary', red: 'text-red-vivid' } as const

function BotRow({
  bot,
  now,
  isStopping,
  onRun,
  onStop,
}: {
  bot: CowatchBotSummary
  now: number
  isStopping: boolean
  onRun: (bot: CowatchBotSummary) => void
  onStop: (bot: CowatchBotSummary) => void
}) {
  const name = accountName(bot.account)
  const run = bot.run
  const pill = statusPill(run.status)
  const end = run.status === 'OFF' ? endReasonOf(run.endReason) : null
  const stale = isReportStale(run, now)
  const command = commandOf(run.status)
  const progress = run.status === 'RUNNING' ? run.progress : null

  return (
    <tr className={TABLE.row} aria-label={name}>
      <td className={TABLE.td}>
        <Link
          to="/cowatch/bots/$botId"
          params={{ botId: bot.botId }}
          className="flex flex-col gap-0.5"
        >
          <span className="font-bold">{name}</span>
          {bot.account.nickname !== null &&
            bot.account.nicknameCode !== null && (
              <span className="text-secondary/70 text-[10px]">
                #{bot.account.nicknameCode}
              </span>
            )}
        </Link>
      </td>
      <td className={TABLE.td}>
        <div className="flex flex-col gap-0.5">
          <span>{titleName(bot.title)}</span>
          <span className="text-secondary/70 text-[10px]">
            {`${rangeText(bot.range)} · ${bot.playableCount}화`}
          </span>
        </div>
      </td>
      <td className={TABLE.td}>{bot.roomTitle}</td>
      <td className={TABLE.td}>
        <div className="flex flex-col items-start gap-1">
          <Pill tone={pill.tone}>{pill.label}</Pill>
          {end !== null && (
            <span className={`text-[10px] ${LINE_TONE[end.tone]}`}>
              {end.line}
            </span>
          )}
        </div>
      </td>
      <td className={TABLE.td}>
        {run.status === 'OPENING' ? (
          <span>{BOT_MESSAGES.opening}</span>
        ) : progress !== null ? (
          <PositionCell bot={bot} progress={progress} now={now} />
        ) : (
          <span>—</span>
        )}
      </td>
      <td className={TABLE.td}>
        {progress !== null ? `${progress.viewerCount}명` : '—'}
      </td>
      <td
        className={`${TABLE.td} ${stale ? 'text-orange-vivid font-bold' : ''}`}
        data-stale={stale ? 'true' : undefined}
      >
        {run.lastReportAt === null ? '—' : relativeTime(run.lastReportAt, now)}
      </td>
      <td className={TABLE.td}>
        {command === 'run' && (
          <button
            type="button"
            className={BUTTON.smallDark}
            onClick={() => onRun(bot)}
          >
            {BOT_MESSAGES.run}
          </button>
        )}
        {command === 'stop' && (
          <button
            type="button"
            className={BUTTON.small}
            disabled={isStopping}
            onClick={() => onStop(bot)}
          >
            {BOT_MESSAGES.stop}
          </button>
        )}
      </td>
      <td className={`${TABLE.td} text-right`}>
        <Link
          to="/cowatch/bots/$botId"
          params={{ botId: bot.botId }}
          className={BUTTON.small}
        >
          {BOT_MESSAGES.manage}
        </Link>
      </td>
    </tr>
  )
}

function PositionCell({
  bot,
  progress,
  now,
}: {
  bot: CowatchBotSummary
  progress: NonNullable<CowatchBotSummary['run']['progress']>
  now: number
}) {
  const position = shownPosition(bot.run, progress, now)
  const remaining = formatRemaining(position.remainingMs)
  const next = progress.nextEpisode
  return (
    <div className="flex flex-col gap-0.5">
      <span>
        {`${episodeCode(progress.episode)} · ${formatClock(position.shownMs / 1000)} / ${formatClock(position.lengthMs / 1000)}`}
      </span>
      <span className="text-secondary/70 text-[10px]">
        {next === null
          ? `끝까지 ${remaining}`
          : `${episodeCode(next)}까지 ${remaining}`}
      </span>
    </div>
  )
}
