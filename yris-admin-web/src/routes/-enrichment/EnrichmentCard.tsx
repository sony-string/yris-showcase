import { Link } from '@tanstack/react-router'
import { blockLabel } from '@/lib/block-labels'
import type { WorkspaceTabPath } from '@/lib/workspace-tabs'
import type { EnrichmentCandidate } from '@/schemas/enrichment'
import { CandidateDisclosure } from './CandidateDisclosure'
import {
  BADGE_FAIL,
  BADGE_PASS,
  BADGE_PENDING,
  DANGER_BUTTON,
  OUTLINE_BUTTON,
  SOLID_BUTTON,
} from './controls'
import { HarnessFindings } from './HarnessFindings'
import {
  CONDITION_BADGES,
  ENRICHMENT_MESSAGES,
  describeStopReason,
} from './messages'
import type { RequestFailure } from './messages'

interface EnrichmentCardProps {
  animeId: string
  candidate: EnrichmentCandidate
  /** 그 카드가 마지막으로 받은 실패 — 화면 상단에 모으지 않고 카드 안에 붙인다(SPEC §3). */
  failure: RequestFailure | null
  onPromote: () => void
  onReject: () => void
  onWithdraw: () => void
  /** 재시도가 곧 복구인 갈래에서만 그린다 — 같은 조작을 같은 입력으로 다시 연다. */
  onRetry: () => void
}

/**
 * 대조하러 갈 자리 — 글로서리 탭.
 *
 * 경로를 탭 목록의 타입으로 들어 그 탭의 좁히기 기본값을 이 파일이 베껴 두지 않는다. 글로서리
 * 탭은 필드마다 `catch`가 걸려 있어 좁히기 없이 들어가면 「전체 · 1쪽」으로 선다.
 */
const GLOSSARY_TAB: WorkspaceTabPath = '/anime/$animeId/glossaries'

/** 조건 5종의 통과 여부 — 배지 순서는 조건 번호 순이다. */
function conditionFlags(candidate: EnrichmentCandidate) {
  return [
    candidate.conditionLineCite,
    candidate.conditionConfidence,
    candidate.conditionNoForwardBleed,
    candidate.conditionHarness,
    candidate.conditionNoNewEntity,
  ]
}

/** `NUMERIC(4,3)` 자리 — 계약이 소수 셋째 자리까지 들고 있어 그대로 세 자리로 그린다. */
function formatScore(score: number | null, missing: string) {
  return score === null ? missing : score.toFixed(3)
}

/**
 * 후보 카드 한 장 — 재료 12종을 모두 세우고, 판정 축이 조작 자격을 정한다(SD-1·SD-7 · FR-6).
 *
 * 빈 값은 **여덟 갈래로 갈라** 적는다. 하나의 「없음」으로 뭉치면 화면이 없는 사실을 만든다.
 * 접힘이 걸리는 자리는 둘(구조 본문 전량·하네스 지적 두 번째부터)이고, 접힌 상태에서도 본문
 * 문장·첫 지적·정지 사유는 그대로 보인다.
 */
export function EnrichmentCard({
  animeId,
  candidate,
  failure,
  onPromote,
  onReject,
  onWithdraw,
  onRetry,
}: EnrichmentCardProps) {
  const isPending = candidate.decision !== 'none'
  const pendingBadge =
    candidate.decision === 'promote'
      ? ENRICHMENT_MESSAGES.promotePendingBadge
      : ENRICHMENT_MESSAGES.rejectPendingBadge

  return (
    <article
      aria-label={`${candidate.episodeN}화 · ${blockLabel(candidate.blockType)} 후보`}
      className="border-border bg-surface flex flex-col gap-3 rounded-lg border px-[18px] py-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <h3 className="text-primary text-[15px] font-bold">
            {candidate.episodeN}화
          </h3>
          <span className="text-secondary text-[12.5px]">
            {ENRICHMENT_MESSAGES.targetLabelTitle}{' '}
            {candidate.targetLabel ?? ENRICHMENT_MESSAGES.missingTargetLabel}
          </span>
          <span className="text-secondary text-[12.5px]">
            {ENRICHMENT_MESSAGES.blockTypeTitle}{' '}
            {blockLabel(candidate.blockType)}
          </span>
        </div>
        {isPending && <span className={BADGE_PENDING}>{pendingBadge}</span>}
      </div>

      <div
        className="flex flex-wrap items-center gap-[6px]"
        role="group"
        aria-label={ENRICHMENT_MESSAGES.conditionTitle}
      >
        {CONDITION_BADGES.map((badge, index) => {
          const passed = conditionFlags(candidate)[index]
          return (
            <span
              key={badge.condition}
              className={passed ? BADGE_PASS : BADGE_FAIL}
            >
              {badge.label} {passed ? '✓' : '×'}
            </span>
          )
        })}
      </div>

      <p className="text-secondary text-[12.5px]">
        {ENRICHMENT_MESSAGES.confidenceTitle}{' '}
        {formatScore(
          candidate.confidenceScore,
          ENRICHMENT_MESSAGES.missingConfidence,
        )}{' '}
        · {ENRICHMENT_MESSAGES.thresholdTitle}{' '}
        {formatScore(
          candidate.thresholdT,
          ENRICHMENT_MESSAGES.missingThreshold,
        )}
      </p>

      <p className="text-primary text-[13px]">
        {ENRICHMENT_MESSAGES.contentTitle}{' '}
        {candidate.candidateContent === ''
          ? ENRICHMENT_MESSAGES.brokenContent
          : candidate.candidateContent}
      </p>

      {/* 승격하면 저장될 값 그대로를 보인다 — 블록 렌더러로 그리지 않는다(SD-7 · SPEC §3). */}
      <CandidateDisclosure
        openLabel={`${ENRICHMENT_MESSAGES.payloadTitle} 보기`}
        closeLabel={`${ENRICHMENT_MESSAGES.payloadTitle} 접기`}
      >
        <pre className="border-border bg-muted text-primary w-full overflow-x-auto rounded-[8px] border px-[12px] py-[9px] text-[12px]">
          {JSON.stringify(candidate.candidatePayload, null, 2)}
        </pre>
      </CandidateDisclosure>

      <p className="text-secondary text-[12.5px]">
        {ENRICHMENT_MESSAGES.citationTitle}{' '}
        {candidate.citationLines.length === 0
          ? ENRICHMENT_MESSAGES.emptyCitations
          : candidate.citationLines.join(', ')}
      </p>

      <div className="flex flex-col gap-1 text-[12.5px]">
        <p className="text-secondary">
          {ENRICHMENT_MESSAGES.entityRefTitle}{' '}
          {candidate.entityRefs.length === 0
            ? ENRICHMENT_MESSAGES.emptyEntityRefs
            : candidate.entityRefs.join(', ')}
        </p>
        {/* 뷰가 등재 여부를 싣지 않는다 — 간극을 적고 대조할 자리로 가는 길을 낸다(ARCH §7). */}
        <p className="text-secondary">
          {ENRICHMENT_MESSAGES.entityRefGap} —{' '}
          <Link
            to={GLOSSARY_TAB}
            params={{ animeId }}
            className="text-brand-coral font-bold"
          >
            {ENRICHMENT_MESSAGES.entityRefGapLink}
          </Link>
        </p>
      </div>

      <p className="text-secondary text-[12.5px]">
        {ENRICHMENT_MESSAGES.stopReasonTitle}{' '}
        {candidate.harnessStopReason === null
          ? ENRICHMENT_MESSAGES.harnessNotRun
          : describeStopReason(candidate.harnessStopReason)}
      </p>

      <HarnessFindings findings={candidate.harnessFindings} />

      {failure && (
        <div className="flex flex-wrap items-center gap-3">
          <p role="alert" className="text-error text-[12.5px]">
            {failure.message}
          </p>
          {failure.retryable && (
            <button type="button" className={OUTLINE_BUTTON} onClick={onRetry}>
              {ENRICHMENT_MESSAGES.retry}
            </button>
          )}
        </div>
      )}

      <div className="flex flex-wrap items-center gap-2">
        <button
          type="button"
          className={SOLID_BUTTON}
          disabled={isPending}
          onClick={onPromote}
        >
          {ENRICHMENT_MESSAGES.promoteAction}
        </button>
        <button
          type="button"
          className={DANGER_BUTTON}
          disabled={isPending}
          onClick={onReject}
        >
          {ENRICHMENT_MESSAGES.rejectAction}
        </button>
        {/* 판정 버튼이 죽은 그 자리에 취소가 선다 — 시안에 없는 자리다(SPEC §1 갈림 2). */}
        {isPending && (
          <>
            <button
              type="button"
              className={OUTLINE_BUTTON}
              onClick={onWithdraw}
            >
              {ENRICHMENT_MESSAGES.withdrawAction}
            </button>
            <span className="text-secondary text-[12px]">
              {ENRICHMENT_MESSAGES.pendingNotice}
            </span>
          </>
        )}
      </div>
    </article>
  )
}
