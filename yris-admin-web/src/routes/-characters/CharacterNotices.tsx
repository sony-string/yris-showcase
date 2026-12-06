import { Link } from '@tanstack/react-router'
import {
  CHARACTER_MESSAGES,
  formatPendingBanner,
  formatSignalBasis,
} from './messages'

interface CharacterNoticesProps {
  animeId: number
  observedAt: string | null
  pendingCount: number
}

/**
 * 표 위 안내 띠 — 신호 기준 시각 · 결정이 들어가는 때 · 결정 기록 자리. 반영 대기 결정이 있으면 그 수와
 * 반영 실행 자리(작품 개요 탭)를 한 줄 더 세운다.
 *
 * 결정은 즉시 반영이 아니다 — 띠를 상주시켜야 나중에 들어온 어드민도 「왜 행이 그대로인가」를 안다.
 */
export function CharacterNotices({
  animeId,
  observedAt,
  pendingCount,
}: CharacterNoticesProps) {
  const params = { animeId: String(animeId) }

  return (
    <>
      <div className="border-border bg-surface text-secondary flex flex-wrap items-center gap-x-6 gap-y-2 rounded-[10px] border px-4 py-3 text-[13px]">
        <p>
          <strong className="text-primary">
            {CHARACTER_MESSAGES.basisLabel}
          </strong>{' '}
          <span>
            {observedAt === null
              ? CHARACTER_MESSAGES.noSignalRecord
              : formatSignalBasis(observedAt)}
          </span>
        </p>
        <p>
          <strong className="text-primary">
            {CHARACTER_MESSAGES.timingLabel}
          </strong>{' '}
          <span>{CHARACTER_MESSAGES.timing}</span>
        </p>
        <p>
          <strong className="text-primary">
            {CHARACTER_MESSAGES.recordLabel}
          </strong>{' '}
          <Link
            to="/anime/$animeId/activities"
            params={params}
            className="text-brand-coral font-bold"
          >
            {CHARACTER_MESSAGES.recordLink}
          </Link>
          {CHARACTER_MESSAGES.recordTail}
        </p>
      </div>

      {pendingCount > 0 && (
        <div className="border-brand-coral-soft bg-brand-coral-tint flex flex-wrap items-center justify-between gap-3 rounded-[10px] border px-4 py-3">
          <p className="text-primary text-[13px] font-bold">
            {formatPendingBanner(pendingCount)}
          </p>
          <Link
            to="/anime/$animeId/overviews"
            params={params}
            className="text-brand-coral text-[13px] font-bold"
          >
            {CHARACTER_MESSAGES.overviewLink}
          </Link>
        </div>
      )}
    </>
  )
}
