import { useState } from 'react'
import { Button } from '@astryxdesign/core'
import type { PublishAxis } from '@/schemas/publish'
import { ConfirmStrip } from './ConfirmStrip'
import { PublishResult } from './PublishResult'
import { useBoundaryPublish } from './use-boundary-publish'
import { useEpisodeVisibility } from './use-episode-visibility'
import {
  PUBLISH_MESSAGES,
  formatAxisDivergence,
  formatPendingSummary,
  formatPublishImpact,
} from './messages'

interface PublishActionBarProps {
  animeId: number
  axis: PublishAxis
}

/**
 * 대기 요약 · 인라인 확인 · 실행 · 결과 · 회차 여닫기 (FR-9·12·15·16).
 *
 * **모달을 쓰지 않는다**(ARCH §3 · US-3.1) — 확인은 이 줄 안에서 끝난다. 진행률·단계 수도
 * 그리지 않는다: 요청 하나가 끝까지 도는 동기 실행이라 화면이 중간을 모른다(ARCH §6 D-1).
 * 같은 이유로 「창을 닫아도 계속된다」류의 안내도 없다 — 워커가 없어 성립하지 않는다(ARCH §7).
 *
 * 회차 여닫기가 여기 서는 것은 시안(146.2A·5B)의 배치다. 상태 chip은 경계 줄에 있어
 * **게시 축 pill과 다른 자리**를 지킨다(FR-16 · SC-9).
 */
export function PublishActionBar({ animeId, axis }: PublishActionBarProps) {
  const [isConfirming, setIsConfirming] = useState(false)
  const [isHidingEpisode, setIsHidingEpisode] = useState(false)
  const publish = useBoundaryPublish(animeId)
  const episode = useEpisodeVisibility(animeId)

  const { boundary, metrics, meta, episodeVisibility } = axis
  const selected = boundary.selected
  const episodeId = boundary.episodeId
  // 게시 대상이 0건이면 실행 수단을 제공하지 않는다(FR-9) — 시안이 활성으로 그린 자리다(§6.7 ④).
  const canPublish =
    meta.publishedAt !== null && metrics.pending > 0 && selected !== null

  function handlePublish() {
    if (selected === null) return
    setIsConfirming(false)
    publish.run(selected)
  }

  function handleEpisodeToggle() {
    if (episodeId === null) return
    // **닫는 방향만 확인을 받는다** — 여는 방향은 보이는 것이 늘 뿐이라 되돌릴 손해가 없다.
    if (episodeVisibility === 'opened') {
      setIsHidingEpisode(true)
      return
    }
    episode.toggleEpisode(episodeId, 'opened')
  }

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-start justify-between gap-4">
        <div className="min-w-0">
          <p className="text-primary text-[13px] font-bold">
            {summaryLine(axis, canPublish)}
          </p>
          <p className="text-secondary mt-0.5 text-[12px]">
            {summaryHint(axis)}
          </p>
        </div>

        <div className="flex shrink-0 items-center gap-2">
          {/*
           * 확인 중에는 이 버튼을 확인 줄이 **대신한다** — 확정 버튼과 이름이 같아 남겨 두면
           * 화면에 같은 이름의 버튼이 둘 생긴다(`design-system.md` §7 고유 이름).
           */}
          {episodeId !== null &&
            episodeVisibility !== null &&
            !isHidingEpisode && (
              <Button
                variant="secondary"
                size="sm"
                label={
                  episodeVisibility === 'opened'
                    ? PUBLISH_MESSAGES.episodeHideAction
                    : PUBLISH_MESSAGES.episodeOpenAction
                }
                isLoading={episode.isPending}
                onClick={handleEpisodeToggle}
              />
            )}
          <Button
            variant="primary"
            size="sm"
            label={PUBLISH_MESSAGES.publishAction}
            isDisabled={!canPublish}
            onClick={() => setIsConfirming(true)}
          />
        </div>
      </div>

      {/* 확인 줄 둘이 동시에 열려도 막지 않는다 — 서로 다른 축이라 뜻이 갈리지 않는다(§5.2 5항). */}
      {isConfirming && (
        <ConfirmStrip
          message={formatPublishImpact(
            axis.pendingItems.length,
            metrics.pending,
          )}
          confirmLabel={PUBLISH_MESSAGES.publishConfirmAction}
          isRunning={publish.isPending}
          onCancel={() => setIsConfirming(false)}
          onConfirm={handlePublish}
        />
      )}

      {isHidingEpisode && episodeId !== null && (
        <ConfirmStrip
          message={`${selected}화를 사용자 화면에서 가립니다.`}
          confirmLabel={PUBLISH_MESSAGES.episodeHideAction}
          isRunning={episode.isPending}
          onCancel={() => setIsHidingEpisode(false)}
          onConfirm={() => {
            setIsHidingEpisode(false)
            episode.toggleEpisode(episodeId, 'closed')
          }}
        />
      )}

      {publish.isPending && (
        <p role="status" className="text-secondary text-[12.5px]">
          {PUBLISH_MESSAGES.publishRunning}
        </p>
      )}

      {publish.result && (
        <PublishResult
          result={publish.result}
          isRetrying={publish.isPending}
          onRetry={handlePublish}
        />
      )}

      {publish.failure && (
        <p role="alert" className="text-brand-coral text-[12.5px]">
          {publish.failure}
        </p>
      )}
      {episode.failure && (
        <p role="alert" className="text-brand-coral text-[12.5px]">
          {episode.failure}
        </p>
      )}

      {/* 두 축이 갈렸다는 사실은 pill·chip이 떨어져 있어 놓치기 쉽다 — 한 줄로 못 박는다. */}
      {metrics.published > 0 &&
        episodeVisibility === 'closed' &&
        selected !== null && (
          <p
            role="status"
            className="bg-brand-coral-tint border-brand-coral-soft text-brand-coral rounded-[10px] border px-3 py-2.5 text-[12px] font-bold"
          >
            {formatAxisDivergence(selected)}
          </p>
        )}
    </div>
  )
}

/** 대기 요약 한 줄 — 막힌 이유가 있으면 그 이유가 요약을 대신한다(FR-8 · SC-2). */
function summaryLine(axis: PublishAxis, canPublish: boolean): string {
  if (axis.meta.publishedAt === null) return PUBLISH_MESSAGES.metaFirst
  if (canPublish) {
    return formatPendingSummary(axis.pendingItems.length, axis.metrics.pending)
  }
  return axis.rows.length === 0
    ? PUBLISH_MESSAGES.tableEmptyBeforeApproval
    : PUBLISH_MESSAGES.allPublished
}

/** 보조 줄은 요약이 말한 상태의 «다음 수»를 적는다 — 시안 146.1B·6A의 두 줄 짜임이다. */
function summaryHint(axis: PublishAxis): string {
  if (axis.meta.publishedAt === null) {
    return '작품·회차가 서빙 DB에 없으면 게시본이 올라가도 사용자가 닿을 길이 없습니다.'
  }
  return axis.rows.length === 0
    ? PUBLISH_MESSAGES.publishHintBeforeApproval
    : PUBLISH_MESSAGES.publishHint
}
