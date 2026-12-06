import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { Badge, Button } from '@astryxdesign/core'
import type { JobRow } from '@/schemas/anime-overview'
import {
  FACT_APPLY_JOB_TYPE,
  HALTED_STAGE_LABEL,
  SKIPPED_STAGE_LABEL,
  buildStageViews,
  describeJobStatus,
  describeStage,
  describeStageStatus,
  formatEpisodeRange,
  formatJobType,
  formatTimestamp,
} from './job-display'
import type { StageView } from './job-display'
import { formatCancelStamp } from './messages'

interface JobHistoryRowProps {
  animeId: string
  job: JobRow
  isExpanded: boolean
  onToggle: () => void
  /** 이 잡을 취소할 수 있으면 사유 모달을 여는 콜백, 아니면 null. */
  onCancel: (() => void) | null
  /** 재시도 버튼. 잠겨 있으면 `lockReason`이 사유를 들고 온다. */
  retry: { onRetry: () => void; lockReason: string | null } | null
  /** 조작 응답으로 방금 받은 접수 스탬프. 다음 폴링이 같은 값으로 덮는다. */
  acceptedStamp: { requestedAt: string; requestedBy: string } | null
}

/**
 * 상태 표식 한 벌 — 원의 색과 기호. 배지가 글자로 말한 상태를 눈이 먼저 잡도록 한 번 더 준다.
 * 모르는 상태에는 색을 고르지 않는다(회색 점) — 배지가 받은 문자열을 그대로 말하는 것으로 족하다.
 */
interface StatusMark {
  glyph: ReactNode
  tone: string
}

/** 진행 화살표 — 「→」 글리프는 이 크기에서 가로줄 하나로 보여 선명한 SVG로 그린다. */
function ArrowGlyph() {
  return (
    <svg
      viewBox="0 0 12 12"
      className="h-[0.75em] w-[0.75em]"
      fill="none"
      aria-hidden="true"
    >
      <path
        d="M2.5 6h6.5M6.2 2.8 9.4 6l-3.2 3.2"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

/** 접기 화살표 — 펼치면 뒤집힌다. 헤더 버튼 오른끝에 붙어 조작 클러스터와 갈라선다. */
function ChevronGlyph({ expanded }: { expanded: boolean }) {
  return (
    <svg
      viewBox="0 0 12 12"
      className={`text-secondary ml-auto h-3 w-3 shrink-0 transition-transform ${
        expanded ? 'rotate-180' : ''
      }`}
      fill="none"
      aria-hidden="true"
    >
      <path
        d="M2.5 4.5 6 8l3.5-3.5"
        stroke="currentColor"
        strokeWidth="1.8"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

const NEUTRAL_MARK: StatusMark = { glyph: '·', tone: 'bg-muted text-secondary' }

const JOB_STATUS_MARKS: Record<string, StatusMark> = {
  running: {
    glyph: <ArrowGlyph />,
    tone: 'bg-orange-subtle text-orange-vivid',
  },
  succeeded: { glyph: '✓', tone: 'bg-green-subtle text-green-vivid' },
  failed: { glyph: '!', tone: 'bg-red-subtle text-red-vivid' },
}

/** 단계 카드 한 장의 옷 — 카드 틴트·테두리와 표식 원. */
interface StageTone {
  card: string
  mark: StatusMark
}

const NEUTRAL_STAGE_TONE: StageTone = {
  card: 'border-border',
  mark: NEUTRAL_MARK,
}

const STAGE_TONES: Record<string, StageTone> = {
  done: {
    card: 'border-border bg-green-subtle',
    mark: { glyph: '✓', tone: 'bg-green-ring text-on-dark' },
  },
  running: {
    card: 'border-orange-ring bg-orange-subtle',
    mark: { glyph: <ArrowGlyph />, tone: 'bg-orange-ring text-on-dark' },
  },
  failed: {
    card: 'border-red-ring bg-red-subtle',
    mark: { glyph: '!', tone: 'bg-red-ring text-on-dark' },
  },
  pending: { card: 'border-border border-dashed', mark: NEUTRAL_MARK },
}

/** 그 잡 유형이 돌지 않은 단계 — 응답은 완료라도 녹색 ✓로 그리지 않는다(무채색). */
const SKIPPED_STAGE_TONE: StageTone = {
  card: 'border-border border-dashed',
  mark: { glyph: '–', tone: 'bg-muted text-secondary' },
}

/** 실패 뒤로 남은 대기 — 점선에 ⊘를 달아 "여기서 멈췄다"를 대기와 갈라 보여 준다. */
const HALTED_STAGE_TONE: StageTone = {
  card: 'border-border border-dashed bg-muted',
  mark: { glyph: '⊘', tone: 'bg-muted text-secondary' },
}

/** 상태 표식 원. 상태는 옆의 글자가 이미 말하므로 보조 기술에는 읽히지 않는다. */
function StatusDot({ mark, size }: { mark: StatusMark; size: 'sm' | 'md' }) {
  const box =
    size === 'md' ? 'h-5 w-5 text-[11px]' : 'h-4 w-4 text-[10px] shrink-0'

  return (
    <span
      aria-hidden="true"
      className={`inline-flex items-center justify-center rounded-full font-bold ${box} ${mark.tone}`}
    >
      {mark.glyph}
    </span>
  )
}

/** 9단계 카드 한 장 — 단계 이름·상태·유닛/성공/격리 수. */
function StageCard({ view, jobType }: { view: StageView; jobType: string }) {
  const { key, state, isHalted, isSkipped } = view
  const tone = isSkipped
    ? SKIPPED_STAGE_TONE
    : isHalted
      ? HALTED_STAGE_TONE
      : (STAGE_TONES[state.status] ?? NEUTRAL_STAGE_TONE)
  const statusLabel = isSkipped
    ? SKIPPED_STAGE_LABEL
    : isHalted
      ? HALTED_STAGE_LABEL
      : describeStageStatus(state.status)

  return (
    <li
      className={`flex flex-col gap-1 rounded-[8px] border px-3 py-2 ${tone.card}`}
    >
      <span className="flex items-center gap-1.5">
        <StatusDot mark={tone.mark} size="sm" />
        <span className="text-primary font-mono text-[12px]">{key}</span>
      </span>
      <span className="text-secondary text-[11px]">
        {`${describeStage(key, jobType)} · ${statusLabel} · 유닛 ${state.unitCount} · 성공 ${state.succeededCount} · 격리 ${state.isolatedCount}`}
      </span>
    </li>
  )
}

/** 실행 이력의 잡 한 건. 접힌 행은 요약, 펼침은 9단계·실패 사유·취소 접수를 그린다. */
export function JobHistoryRow({
  animeId,
  job,
  isExpanded,
  onToggle,
  onCancel,
  retry,
  acceptedStamp,
}: JobHistoryRowProps) {
  const status = describeJobStatus(job.status)
  const mark = JOB_STATUS_MARKS[job.status] ?? NEUTRAL_MARK
  const panelId = `job-stages-${job.jobId}`
  const isFactApply = job.jobType === FACT_APPLY_JOB_TYPE
  const requested = formatEpisodeRange(
    job.requestedRange,
    job.requestedIsEmpty,
    job.jobType,
  )
  const effective = formatEpisodeRange(job.effectiveRange, job.effectiveIsEmpty)
  const cancelStamp =
    job.cancelRequestedAt && job.cancelRequestedBy
      ? formatCancelStamp(job.cancelRequestedBy, job.cancelRequestedAt)
      : acceptedStamp
        ? formatCancelStamp(
            acceptedStamp.requestedBy,
            acceptedStamp.requestedAt,
          )
        : null

  return (
    <li
      className={`rounded-[12px] border px-4 py-3 ${
        job.status === 'running' ? 'border-orange-ring' : 'border-border'
      }`}
    >
      {/*
        헤더 한 줄 = 토글 버튼(요약 텍스트 전체) + 조작 클러스터. 조작을 버튼 밖에 두어야
        버튼 속 버튼이 안 생기고, 펼침 패널이 행 전폭을 쓴다 — 잠금 사유도 이 줄에 한 줄로 선다.
      */}
      <div className="flex items-center gap-3">
        <button
          type="button"
          aria-expanded={isExpanded}
          aria-controls={panelId}
          onClick={onToggle}
          className="flex min-w-0 flex-1 flex-wrap items-center gap-2 bg-transparent text-left text-[13px]"
        >
          <StatusDot mark={mark} size="md" />
          <span className="text-primary font-mono text-[14px]">
            {formatJobType(job.jobType)}
          </span>
          <Badge
            variant={status.variant}
            label={status.label}
            className={status.isWeakened ? 'opacity-70' : undefined}
          />
          <span className="text-primary">
            {job.requestedIsEmpty || isFactApply
              ? requested
              : `요청 ${requested} · 실효 ${effective}`}
          </span>
          <span className="text-secondary">
            {`발주 ${formatTimestamp(job.queuedAt)}`}
          </span>
          <ChevronGlyph expanded={isExpanded} />
        </button>

        <span className="flex shrink-0 items-center gap-2">
          {job.traceUrl && (
            <a
              href={job.traceUrl}
              target="_blank"
              rel="noreferrer"
              // 행마다 같은 문구가 반복되므로 접근 가능 이름에 발주 시각을 붙여 고유하게 만든다.
              aria-label={`트레이스 열기 (${formatTimestamp(job.queuedAt)})`}
              className="text-brand-coral text-[13px] underline"
            >
              트레이스 열기
            </a>
          )}
          {retry?.lockReason && (
            <span className="text-secondary text-[12px] whitespace-nowrap">
              {retry.lockReason}
            </span>
          )}
          {retry && (
            <Button
              variant="primary"
              size="sm"
              label="재시도"
              aria-label={`재시도 (${formatTimestamp(job.queuedAt)})`}
              isDisabled={retry.lockReason != null}
              onClick={retry.onRetry}
            />
          )}
          {onCancel && (
            <Button
              variant="secondary"
              size="sm"
              label="취소"
              aria-label={`잡 취소 (${formatTimestamp(job.queuedAt)})`}
              onClick={onCancel}
            />
          )}
        </span>
      </div>

      {isExpanded && (
        <div id={panelId} className="mt-3 flex flex-col gap-3">
          {job.failureReason && (
            <p className="bg-red-subtle text-red-vivid flex flex-wrap items-center gap-2 rounded-[8px] px-3 py-2 text-[13px]">
              <span className="bg-red-vivid text-on-dark rounded-full px-2 py-0.5 text-[11px]">
                실패 원인
              </span>
              {job.failureReason}
            </p>
          )}
          {isFactApply && job.status === 'failed' && (
            <Link
              to="/anime/$animeId/facts"
              params={{ animeId }}
              className="text-brand-coral text-[13px] font-bold"
            >
              사실 목록에서 확인
            </Link>
          )}

          {cancelStamp && (
            <p className="text-secondary text-[13px]">{cancelStamp}</p>
          )}

          <ul aria-label="단계 진행" className="grid grid-cols-9 gap-2">
            {buildStageViews(job.stageStates, job.jobType).map((view) => (
              <StageCard key={view.key} view={view} jobType={job.jobType} />
            ))}
          </ul>
        </div>
      )}
    </li>
  )
}
