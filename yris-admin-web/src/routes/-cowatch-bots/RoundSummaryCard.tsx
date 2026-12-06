import type { ReactNode } from 'react'
import { isProvider, providerLabel } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchBotSettings } from '@/schemas/cowatch-bots'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { episodeCode, waitNoticeTimingText } from './display'
import {
  BOT_MESSAGES,
  RUNTIME_BASIS_TEXT,
  missingRuntimeText,
} from './messages'
import {
  formatLeadBefore,
  formatLengthRange,
  formatRoundTotal,
  roundSummary,
} from './summary'
import type { RoundSummary } from './summary'

function Card({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section
      aria-label={title}
      className="bg-surface flex flex-col gap-3 rounded-[14px] px-6 py-5"
    >
      <h2 className="text-primary text-[13px] font-bold">{title}</h2>
      {children}
    </section>
  )
}

function Row({
  label,
  value,
  tone,
}: {
  label: string
  value: string
  tone?: 'coral'
}) {
  return (
    <div className="flex items-center justify-between gap-3 text-[12px]">
      <dt className="text-secondary">{label}</dt>
      <dd
        className={`font-bold ${tone === 'coral' ? 'text-brand-coral' : 'text-primary'}`}
      >
        {value}
      </dd>
    </div>
  )
}

/** 대기 안내 요약 줄의 입력 — 시점은 정수가 아니면(입력 중) null. */
export interface WaitNoticeInput {
  leadSec: number | null
  nextEpisodeText: string
  finalEpisodeText: string
}

/**
 * 한 바퀴 요약(307.3A 오른쪽) — 입력이 바뀔 때마다 다시 계산한다(§3.3). 도는 회차·길이는 고른 OTT
 * 기준이다. 아래에 대기 안내 줄(「다음 화 2분 전」·「꺼짐」)을 붙인다.
 */
export function RoundSummaryCard({
  title,
  provider,
  startId,
  endId,
  endTrimSec,
  waitNotice,
}: {
  title: CowatchTitle | undefined
  provider: Provider
  startId: number | null
  endId: number | null
  endTrimSec: number
  waitNotice: WaitNoticeInput
}) {
  const summary =
    title !== undefined && startId !== null && endId !== null
      ? roundSummary(title.episodes, startId, endId, endTrimSec, provider)
      : null

  return (
    <Card title={BOT_MESSAGES.summaryTitle}>
      {summary === null ? (
        <p className="text-secondary text-[11px]">—</p>
      ) : (
        <SummaryRows summary={summary} />
      )}
      <dl className="flex flex-col gap-2">
        <Row
          label={BOT_MESSAGES.summaryRows.waitNotice}
          value={waitNoticeTimingText(
            waitNotice.leadSec,
            waitNotice.nextEpisodeText,
            waitNotice.finalEpisodeText,
          )}
        />
      </dl>
      <div className="border-border flex flex-col gap-1.5 border-t pt-3">
        <p className="text-secondary/70 text-[10px]">
          {RUNTIME_BASIS_TEXT[provider].summaryNote}
        </p>
        <p className="text-secondary/70 text-[10px]">
          {BOT_MESSAGES.summaryNote2}
        </p>
      </div>
    </Card>
  )
}

function SummaryRows({ summary }: { summary: RoundSummary }) {
  const rows = BOT_MESSAGES.summaryRows
  return (
    <dl className="flex flex-col gap-2">
      <Row label={rows.playable} value={`${summary.playable}화`} />
      <Row label={rows.skipped} value={`${summary.skipped}화`} />
      <Row
        label={rows.length}
        value={
          summary.minLengthSec === null || summary.maxLengthSec === null
            ? '—'
            : formatLengthRange(summary.minLengthSec, summary.maxLengthSec)
        }
      />
      <Row label={rows.total} value={formatRoundTotal(summary.totalSec)} />
      {summary.missingRuntime > 0 && (
        <p className="text-orange-vivid text-[10px]">
          {missingRuntimeText(summary.missingRuntime)}
        </p>
      )}
    </dl>
  )
}

interface Change {
  label: string
  value: string
}

function episodeLabel(
  title: CowatchTitle | undefined,
  cowatchEpisodeId: number,
) {
  const episode = title?.episodes.find(
    (candidate) => candidate.cowatchEpisodeId === cowatchEpisodeId,
  )
  return episode === undefined ? '—' : episodeCode(episode)
}

function onOff(value: boolean) {
  return value ? BOT_MESSAGES.on : BOT_MESSAGES.off
}

/** 설정의 한 바퀴 요약 — 작품을 못 받았거나 모르는 OTT면 null. */
function settingsSummary(
  settings: CowatchBotSettings,
  title: CowatchTitle | undefined,
) {
  if (title === undefined || !isProvider(settings.provider)) return null
  return roundSummary(
    title.episodes,
    settings.startCowatchEpisodeId,
    settings.endCowatchEpisodeId,
    settings.endTrimSec,
    settings.provider,
  )
}

/**
 * 설정 바꾸기의 「바뀌는 점」(307.5B 오른쪽, §3.5) — 바뀐 칸만 「이전 → 새 값」. 줄 순서: OTT · 끝 회차 ·
 * 시작 회차 · 도는 회차 · 한 바퀴 · 방 제목(「바뀜」) · 다시 열기 · 앞당김 · 대기 안내 시점 · 다음 화 안내
 * (「바뀜」) · 마지막 화 안내(「바뀜」).
 */
export function listChanges(
  before: CowatchBotSettings,
  beforeTitle: CowatchTitle | undefined,
  after: CowatchBotSettings,
  afterTitle: CowatchTitle | undefined,
): Change[] {
  const changes: Change[] = []
  if (before.provider !== after.provider) {
    changes.push({
      label: BOT_MESSAGES.providerChangeLabel,
      value: `${providerLabel(before.provider)} → ${providerLabel(after.provider)}`,
    })
  }
  if (before.endCowatchEpisodeId !== after.endCowatchEpisodeId) {
    changes.push({
      label: BOT_MESSAGES.endLabel,
      value: `${episodeLabel(beforeTitle, before.endCowatchEpisodeId)} → ${episodeLabel(afterTitle, after.endCowatchEpisodeId)}`,
    })
  }
  if (before.startCowatchEpisodeId !== after.startCowatchEpisodeId) {
    changes.push({
      label: BOT_MESSAGES.startLabel,
      value: `${episodeLabel(beforeTitle, before.startCowatchEpisodeId)} → ${episodeLabel(afterTitle, after.startCowatchEpisodeId)}`,
    })
  }
  const beforeSummary = settingsSummary(before, beforeTitle)
  const afterSummary = settingsSummary(after, afterTitle)
  if (
    beforeSummary !== null &&
    afterSummary !== null &&
    beforeSummary.playable !== afterSummary.playable
  ) {
    changes.push({
      label: BOT_MESSAGES.summaryRows.playable,
      value: `${beforeSummary.playable}화 → ${afterSummary.playable}화`,
    })
  }
  if (
    beforeSummary !== null &&
    afterSummary !== null &&
    beforeSummary.totalSec !== afterSummary.totalSec
  ) {
    changes.push({
      label: BOT_MESSAGES.summaryRows.total,
      value: `${formatRoundTotal(beforeSummary.totalSec)} → ${formatRoundTotal(afterSummary.totalSec)}`,
    })
  }
  if (before.roomTitle !== after.roomTitle) {
    changes.push({
      label: BOT_MESSAGES.roomTitleLabel,
      value: BOT_MESSAGES.changed,
    })
  }
  if (before.reopenAfterFinal !== after.reopenAfterFinal) {
    changes.push({
      label: BOT_MESSAGES.reopenChangeLabel,
      value: `${onOff(before.reopenAfterFinal)} → ${onOff(after.reopenAfterFinal)}`,
    })
  }
  if (before.endTrimSec !== after.endTrimSec) {
    changes.push({
      label: BOT_MESSAGES.endTrimChangeLabel,
      value: `${before.endTrimSec}초 → ${after.endTrimSec}초`,
    })
  }
  const beforeNotice = before.waitNotice
  const afterNotice = after.waitNotice
  if (beforeNotice.leadSec !== afterNotice.leadSec) {
    changes.push({
      label: BOT_MESSAGES.waitLeadChangeLabel,
      value: `${formatLeadBefore(beforeNotice.leadSec)} → ${formatLeadBefore(afterNotice.leadSec)}`,
    })
  }
  if (beforeNotice.nextEpisodeText !== afterNotice.nextEpisodeText) {
    changes.push({
      label: BOT_MESSAGES.nextNoticeLabel,
      value: BOT_MESSAGES.changed,
    })
  }
  if (beforeNotice.finalEpisodeText !== afterNotice.finalEpisodeText) {
    changes.push({
      label: BOT_MESSAGES.finalNoticeLabel,
      value: BOT_MESSAGES.changed,
    })
  }
  return changes
}

export function ChangesCard({
  changes,
  footer,
}: {
  changes: Change[]
  footer?: ReactNode
}) {
  return (
    <Card title={BOT_MESSAGES.changesTitle}>
      {changes.length === 0 ? (
        <p className="text-secondary text-[11px]">{BOT_MESSAGES.noChanges}</p>
      ) : (
        <dl className="flex flex-col gap-2">
          {changes.map((change) => (
            <Row
              key={change.label}
              label={change.label}
              value={change.value}
              tone="coral"
            />
          ))}
        </dl>
      )}
      {footer}
    </Card>
  )
}
