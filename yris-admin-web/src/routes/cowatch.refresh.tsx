import { useEffect, useState } from 'react'
import { Link, createFileRoute, useBlocker } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  netflixConfigQueryOptions,
  refreshTargetsQueryOptions,
} from '@/api/cowatch-titles'
import { AreaError } from '@/components/AreaError'
import type { CowatchTitleRow } from '@/schemas/cowatch-titles'
import { ExtensionBanner } from './-cowatch-titles/ExtensionBanner'
import { RefreshBoard, stageText } from './-cowatch-titles/RefreshBoard'
import { titleName } from './-cowatch-titles/display'
import {
  COWATCH_MESSAGES,
  EXTENSION_DISCONNECTED_MESSAGE,
  REFRESH_CHIPS,
  REFRESH_MESSAGES,
} from './-cowatch-titles/messages'
import {
  formatElapsed,
  summarizeOutcomes,
} from './-cowatch-titles/refresh-flow'
import {
  BUTTON,
  Banner,
  CountChip,
  PageHeading,
  Pill,
} from './-cowatch-titles/ui'
import type { PillTone } from './-cowatch-titles/ui'
import { useNetflixExtension } from './-cowatch-titles/use-netflix-extension'
import type { NetflixExtension } from './-cowatch-titles/use-netflix-extension'
import { useRefreshRun } from './-cowatch-titles/use-refresh-run'
import type { RefreshRunState } from './-cowatch-titles/use-refresh-run'

/**
 * 정기 갱신(SPEC-FDH-230-web §3.1 정기 갱신, 시안 230.7B~7G, SD-40~SD-42) — 정기 갱신을 켠 작품을
 * 버튼 한 번으로 위에서부터 하나씩 TMDB 다시 받기 → 넷플릭스 다시 수집한다.
 *
 * 화면이 작품마다 기존 요청(#6·#11·#23)을 차례로 부른다(ARCH LD-20) — 일괄 전용 서버 API·스케줄러는
 * 없다. 넷플릭스는 관리자 크롬의 어드민 확장이 읽으므로 확장이 없으면 「업데이트」를 끈다. 결과는 이
 * 화면의 상태에만 있다(SD-42).
 */

export const Route = createFileRoute('/cowatch/refresh')({
  // 실패를 여기서 삼켜야 h1·실행 카드가 남는다 — 로더가 거절하면 라우터 오류 화면이 전부를 덮는다.
  loader: async ({ context }) => {
    await context.queryClient
      .ensureQueryData(refreshTargetsQueryOptions())
      .catch(() => undefined)
  },
  component: RefreshPage,
})

/** 도는 동안 1초마다 다시 그린다 — 「지난 시간」. */
function useNow(isActive: boolean) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!isActive) return
    const timer = setInterval(() => setNow(Date.now()), 1_000)
    return () => clearInterval(timer)
  }, [isActive])
  return now
}

function RefreshPage() {
  const targets = useQuery(refreshTargetsQueryOptions())
  // 넷플릭스 등록 쿼리 설정(#24) — 들어올 때 한 번, 확장 작업이 그 값을 쓴다(LD-4).
  useQuery(netflixConfigQueryOptions())
  const extension = useNetflixExtension()
  const { ensureChecked } = extension
  useEffect(() => ensureChecked(), [ensureChecked])
  const runner = useRefreshRun(extension)
  const { state } = runner
  const isRunning = state.phase === 'running'
  const now = useNow(isRunning)

  // 도는 동안 떠나면 지금 작품에서 멈춘다 — 묻고, 확인할 때만 옮긴다(창 닫기도).
  useBlocker({
    shouldBlockFn: () =>
      isRunning && !window.confirm(REFRESH_MESSAGES.leaveConfirm),
    enableBeforeUnload: isRunning,
  })

  const liveRows = targets.data ?? []
  const rows = state.targets ?? liveRows
  const canStart = !isRunning && extension.isReady && liveRows.length > 0

  return (
    <section className="flex flex-col gap-5">
      <PageHeading
        title={REFRESH_MESSAGES.title}
        description={REFRESH_MESSAGES.description}
        aside={
          <CountChip>
            {headChip(state, extension, targets.data?.length ?? null)}
          </CountChip>
        }
      />

      <RunCard
        rows={rows}
        extension={extension}
        state={state}
        canStart={canStart}
        onRun={() => void runner.run(liveRows)}
        onStop={runner.stop}
      />

      {isRunning && state.current !== null && (
        <>
          <ProgressCard
            state={state}
            rows={rows}
            found={extension.progress.refresh}
            now={now}
          />
          <Banner tone="info" title={REFRESH_MESSAGES.keepOpen} />
        </>
      )}
      {(state.phase === 'done' || state.phase === 'stopped') && (
        <SummaryCard state={state} rows={rows} />
      )}

      <ExtensionBanner extension={extension} />
      {state.halt === 'disconnected' && !isRunning && (
        <Banner
          tone="error"
          title={EXTENSION_DISCONNECTED_MESSAGE}
          role="alert"
        />
      )}

      {targets.isError && state.targets === null ? (
        <div className="bg-surface rounded-[12px] px-6 py-6">
          <AreaError
            area="정기 갱신 대상"
            message={COWATCH_MESSAGES.loadFailed}
            onRetry={() => void targets.refetch()}
          />
        </div>
      ) : targets.data === undefined && state.targets === null ? (
        <p className="text-secondary py-16 text-center text-[13px]">
          {COWATCH_MESSAGES.loading}
        </p>
      ) : rows.length === 0 ? (
        <EmptyCard />
      ) : (
        <RefreshBoard
          rows={rows}
          outcomes={state.outcomes}
          currentId={
            state.current === null
              ? null
              : (rows[state.current]?.cowatchTitleId ?? null)
          }
          stage={state.stage}
          found={extension.progress.refresh}
          canRemove={!isRunning}
          onRemoved={runner.removeTarget}
        />
      )}
    </section>
  )
}

/** 머리 오른쪽 칩(§3.4) — 진행 중 · 끝남 · 멈춤 · 대상 없음 · 확장 확인 필요 · 실행 전. */
function headChip(
  state: RefreshRunState,
  extension: NetflixExtension,
  targetCount: number | null,
): string {
  if (state.phase === 'running' && state.current !== null) {
    return `진행 중 · ${state.current + 1} / ${state.targets?.length ?? 0}`
  }
  if (state.phase === 'done') return '끝남'
  if (state.phase === 'stopped') return '멈춤'
  if (targetCount === 0) return '대상 없음'
  if (
    extension.status === 'missing' ||
    extension.status === 'outdated' ||
    extension.status === 'disabled'
  ) {
    return '확장 확인 필요'
  }
  return '실행 전'
}

/** 확장 칩(§3.4) — 연결됨 · 응답 없음 · 꺼짐 · 업데이트 필요. 확인 중에는 회색으로 둔다. */
function extensionChip(extension: NetflixExtension): {
  label: string
  tone: PillTone
} {
  switch (extension.status) {
    case 'ready':
      return {
        label: `확장 연결됨 · v${extension.version ?? ''}`,
        tone: 'green',
      }
    case 'missing':
      return { label: '확장 응답 없음', tone: 'red' }
    case 'disabled':
      return { label: '확장 꺼짐', tone: 'red' }
    case 'outdated':
      return { label: '확장 업데이트 필요', tone: 'red' }
    default:
      return { label: '확장 확인 중', tone: 'gray' }
  }
}

/** 실행 카드(시안 7B · 409.A4A) — 대상 수·OTT별 작품 수·확장 칩, 오른쪽 버튼 하나. */
function RunCard({
  rows,
  extension,
  state,
  canStart,
  onRun,
  onStop,
}: {
  rows: CowatchTitleRow[]
  extension: NetflixExtension
  state: RefreshRunState
  canStart: boolean
  onRun: () => void
  onStop: () => void
}) {
  // OTT별 붙은 작품 수 — 목록 항목 `ottStatus[].titleCount` 합(SPEC-FDH-409-admin §3.11).
  const ottTotal = (provider: string) =>
    rows.reduce(
      (sum, row) =>
        sum +
        (row.ottStatus.find((ott) => ott.provider === provider)?.titleCount ??
          0),
      0,
    )
  const chip = extensionChip(extension)
  return (
    <div className="bg-surface flex flex-wrap items-center gap-3 rounded-[14px] px-5 py-4">
      <p className="text-primary text-[12px] font-bold">
        {rows.length === 0
          ? '대상 0작품'
          : `대상 ${rows.length}작품 · 넷플릭스 작품 ${ottTotal('NETFLIX')}개 · TVING 작품 ${ottTotal('TVING')}개${ottTotal('COUPANG_PLAY') > 0 ? ` · 쿠팡플레이 작품 ${ottTotal('COUPANG_PLAY')}개` : ''}`}
      </p>
      <Pill tone={chip.tone}>{chip.label}</Pill>
      <span className="ml-auto">
        {state.phase === 'running' ? (
          <button
            type="button"
            className={BUTTON.outline}
            disabled={state.stopRequested}
            onClick={onStop}
          >
            {REFRESH_MESSAGES.stop}
          </button>
        ) : (
          <button
            type="button"
            className={BUTTON.dark}
            disabled={!canStart}
            onClick={onRun}
          >
            {state.phase === 'idle'
              ? REFRESH_MESSAGES.run
              : REFRESH_MESSAGES.rerun}
          </button>
        )}
      </span>
    </div>
  )
}

/** 진행 줄(시안 7C) — 몇째 작품·이름·단계, 지난 시간, 끝난 작품 수 막대. */
function ProgressCard({
  state,
  rows,
  found,
  now,
}: {
  state: RefreshRunState
  rows: CowatchTitleRow[]
  found: number | null
  now: number
}) {
  const index = state.current ?? 0
  const current = rows[index]
  const finished = Object.keys(state.outcomes).length
  const ratio = rows.length === 0 ? 0 : finished / rows.length
  return (
    <div
      role="status"
      aria-label="정기 갱신 진행"
      className="bg-surface flex flex-col gap-3 rounded-[14px] px-5 py-4"
    >
      <div className="flex flex-wrap items-center gap-2">
        <p className="text-primary text-[12px] font-bold">
          {`${index + 1} / ${rows.length} · ${current === undefined ? '' : titleName(current)}`}
        </p>
        <p className="text-secondary text-[12px]">
          {`— ${stageText(state.stage, found)}`}
        </p>
        <p className="text-secondary/70 ml-auto text-[10px]">
          {`지난 시간 ${formatElapsed(now - (state.startedAt ?? now))}`}
        </p>
      </div>
      <div className="bg-muted h-1.5 overflow-hidden rounded-full">
        <div
          className="bg-brand-coral h-full rounded-full"
          style={{ width: `${Math.round(ratio * 100)}%` }}
        />
      </div>
    </div>
  )
}

function pad(value: number) {
  return String(value).padStart(2, '0')
}

/** 요약 줄(시안 7D · 409.A4A) — 끝난 시각·걸린 시간, 칩별 수(0이면 뺌), 새 회차·OTT별 새 링크 합. */
function SummaryCard({
  state,
  rows,
}: {
  state: RefreshRunState
  rows: CowatchTitleRow[]
}) {
  const outcomes = rows
    .map((row) => state.outcomes[row.cowatchTitleId])
    .filter((outcome) => outcome !== undefined)
  const summary = summarizeOutcomes(outcomes)
  // 끝나거나 멈춘 뒤에만 그린다 — 그때는 끝난 시각이 있다.
  const ended = new Date(state.endedAt ?? 0)
  const chips: { label: string; value: number; tone: PillTone }[] = [
    { label: REFRESH_CHIPS.done, value: summary.done, tone: 'green' },
    { label: REFRESH_CHIPS.unchanged, value: summary.unchanged, tone: 'gray' },
    { label: REFRESH_CHIPS.conflict, value: summary.conflict, tone: 'orange' },
    { label: REFRESH_CHIPS.failed, value: summary.failed, tone: 'red' },
  ]
  return (
    <div
      role="status"
      aria-label="정기 갱신 요약"
      className="bg-surface flex flex-wrap items-center gap-2 rounded-[14px] px-5 py-4"
    >
      <p className="text-primary text-[12px] font-bold">
        {`${state.phase === 'done' ? '끝남' : '멈춤'} ${pad(ended.getHours())}:${pad(ended.getMinutes())} · ${formatElapsed((state.endedAt ?? 0) - (state.startedAt ?? 0))}`}
      </p>
      <span aria-hidden className="text-secondary/50 text-[12px]">
        —
      </span>
      {chips
        .filter((chip) => chip.value > 0)
        .map((chip) => (
          <Pill key={chip.label} tone={chip.tone}>
            {`${chip.label} ${chip.value}`}
          </Pill>
        ))}
      <span aria-hidden className="bg-border mx-1 h-4 w-px" />
      <Pill tone="green">{`새 회차 +${summary.added}`}</Pill>
      <Pill tone="green">{`넷플릭스 새 링크 +${summary.netflixLinked}`}</Pill>
      <Pill tone="green">{`TVING 새 링크 +${summary.tvingLinked}`}</Pill>
      {summary.coupangPlayLinked > 0 && (
        <Pill tone="green">{`쿠팡플레이 새 링크 +${summary.coupangPlayLinked}`}</Pill>
      )}
      <p className="text-secondary/70 ml-auto text-[10px]">
        {REFRESH_MESSAGES.resultOnly}
      </p>
    </div>
  )
}

/** 빈 상태(시안 7G). */
function EmptyCard() {
  return (
    <div
      role="status"
      className="bg-surface flex flex-col items-center gap-2 rounded-[14px] py-20 text-center"
    >
      <p className="text-primary text-[14px] font-bold">
        {REFRESH_MESSAGES.emptyTitle}
      </p>
      <p className="text-secondary text-[12px]">
        {REFRESH_MESSAGES.emptyDetail}
      </p>
      <Link
        to="/cowatch/titles"
        search={{ page: 1 }}
        className={`${BUTTON.dark} mt-3`}
      >
        {REFRESH_MESSAGES.toList}
      </Link>
    </div>
  )
}
