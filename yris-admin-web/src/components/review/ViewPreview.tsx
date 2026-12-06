import { useMemo, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { Badge, Button } from '@astryxdesign/core'
import { viewVersionDetailQueryOptions } from '@/api/review'
import type { CardTarget, ReviewViewDetail } from '@/schemas/review'
import { describeBlockType } from './block-types'
import { BlockView } from './renderers/BlockView'
import type { PickMode } from './use-pick-mode'
import { buildPreviewModel } from './renderers/block-renderers'
import {
  REVIEW_MESSAGES,
  formatPastVersionNotice,
  formatViewedVersion,
} from './messages'

interface ViewPreviewProps {
  viewKey: string
  blockType: string
  boundary: number
  lang: string
  detail: ReviewViewDetail
  /** 대표 판 본문으로 보강한 카드 지목 행 — 입구 판정과 같은 목록이다. */
  cardTargets: CardTarget[]
  /** 지금 그릴 판. null이면 대표 판이고, 그때 본문은 상세가 이미 실어 준 payload다. */
  viewedVersion: number | null
  /** 열람 중인 과거 판의 상태 — 알림 문장이 이 값을 밝힌다. */
  viewedVersionStatus: string | null
  /** 대표 판 번호. 판 이력을 아직 못 읽었으면 null이라 판 표기가 서지 않는다. */
  activeVersion: number | null
  animeId: string
  /**
   * 지목 모드 — 값 교정이면 고칠 수 있는 카드가 점선으로 서고 클릭을 받는다. 사실 보기면 원천
   * 사실을 지목할 수 있는 카드에 그 사실 목록으로 가는 링크가 덮인다.
   */
  pickMode: PickMode
  /** 원천 사실을 지목할 수 있는 카드가 하나라도 있는가 — 없으면 사실 보기를 끈다. */
  canPickFacts: boolean
  onToggleFacts: () => void
  onCardSelect: (target: CardTarget, cardLabel: string) => void
  onBackToActiveVersion: () => void
}

/**
 * 프리뷰 — 자체 렌더러 + 검수 보조 오버레이 + 원본 JSON 전환.
 *
 * 판 이력에서 과거 판을 고르면 **이 자리가 그 판의 본문으로 통째로 바뀐다** — 원본 JSON도 같이
 * 그 판을 가리킨다. 대표 판 본문은 이미 받은 상세의 payload를 그대로 쓰고(추가 조회 없음),
 * 과거 판만 고른 판 하나를 단건으로 읽는다. 아는 10종 밖 블록이거나 본문이 계약과 어긋나면
 * 슬러그 라벨과 원본 JSON만으로 선다 — 화면이 죽지 않는다.
 *
 * 판단·조작 패널은 과거 판을 보는 동안에도 대표 판 기준이라, 그동안에는 머리 아래에 그 사실을
 * 밝히는 알림 줄과 대표 판으로 돌아오는 단추가 함께 선다.
 */
export function ViewPreview({
  viewKey,
  blockType,
  boundary,
  lang,
  detail,
  cardTargets,
  viewedVersion,
  viewedVersionStatus,
  activeVersion,
  animeId,
  pickMode,
  canPickFacts,
  onToggleFacts,
  onCardSelect,
  onBackToActiveVersion,
}: ViewPreviewProps) {
  const [isRawJson, setIsRawJson] = useState(false)
  const isPastVersion = viewedVersion !== null
  const versionQuery = useQuery({
    ...viewVersionDetailQueryOptions(viewKey, viewedVersion ?? 0),
    enabled: isPastVersion,
  })

  const payload = isPastVersion ? versionQuery.data?.payload : detail.payload
  const model = useMemo(
    () => buildPreviewModel(blockType, payload, lang),
    [blockType, payload, lang],
  )
  const targetsByPath = useMemo(
    () => new Map(cardTargets.map((target) => [target.viewPath, target])),
    [cardTargets],
  )

  const versionLabel =
    viewedVersion !== null
      ? formatViewedVersion(viewedVersion, false)
      : activeVersion !== null
        ? formatViewedVersion(activeVersion, true)
        : null

  return (
    <section
      aria-label="블록 프리뷰"
      className="border-border bg-surface flex min-w-0 flex-col rounded-lg border"
    >
      <div className="border-border flex items-center justify-between gap-4 border-b px-6 py-3">
        <div className="flex flex-col gap-1">
          <p className="text-secondary flex items-center gap-2 text-[11px] tracking-widest">
            계약 payload 전체 프리뷰
            {versionLabel && (
              <Badge
                variant={isPastVersion ? 'orange' : 'info'}
                label={versionLabel}
              />
            )}
          </p>
          <h2 className="text-primary text-[13px] font-bold">
            {boundary}화까지 본 사용자 기준 · {lang.toUpperCase()}
          </h2>
        </div>
        <div className="flex flex-wrap items-center justify-end gap-2">
          <Link
            to="/anime/$animeId/facts"
            params={{ animeId }}
            search={{ block: blockType }}
            className="text-brand-coral text-[12.5px] font-bold"
          >
            {REVIEW_MESSAGES.factListLink}
          </Link>
          <Button
            variant={pickMode === 'facts' ? 'primary' : 'secondary'}
            size="sm"
            label={
              pickMode === 'facts'
                ? REVIEW_MESSAGES.factPickCancel
                : REVIEW_MESSAGES.factPickToggle
            }
            isDisabled={!canPickFacts}
            onClick={onToggleFacts}
          />
          <Button
            variant="secondary"
            size="sm"
            label={isRawJson ? '프리뷰' : '원본 JSON'}
            onClick={() => setIsRawJson((previous) => !previous)}
          />
        </div>
      </div>

      {!canPickFacts && (
        <p className="text-secondary border-border border-b px-6 py-2 text-[12px]">
          {REVIEW_MESSAGES.factPickNoTargets}
        </p>
      )}
      {pickMode === 'facts' && (
        <p
          role="status"
          className="text-secondary border-border border-b px-6 py-2 text-[12px]"
        >
          {REVIEW_MESSAGES.factPickHint}
        </p>
      )}

      {detail.signals.isolation && (
        <div className="border-border bg-flag-surface border-b px-6 py-2">
          <p className="text-flag-text text-[12px]">
            {detail.reasons.isolation?.code === 'overlay_schema_reject'
              ? REVIEW_MESSAGES.isolationPreviewOverlay
              : REVIEW_MESSAGES.isolationPreview}
          </p>
        </div>
      )}

      {isPastVersion && (
        <div className="border-border bg-flag-surface flex flex-wrap items-center justify-between gap-2 border-b px-6 py-2">
          <p role="status" className="text-flag-text text-[12px]">
            {formatPastVersionNotice(
              viewedVersion,
              viewedVersionStatus ?? '상태 미상',
              activeVersion,
            )}
          </p>
          <Button
            variant="secondary"
            size="sm"
            label={REVIEW_MESSAGES.backToActiveVersion}
            onClick={onBackToActiveVersion}
          />
        </div>
      )}

      {isPastVersion && versionQuery.isPending ? (
        <p className="text-secondary px-6 py-5 text-[13px]">
          {REVIEW_MESSAGES.loading}
        </p>
      ) : isPastVersion && versionQuery.isError ? (
        <p className="text-secondary px-6 py-5 text-[13px]">
          {REVIEW_MESSAGES.versionBodyFailed}
        </p>
      ) : isRawJson ? (
        <pre className="text-secondary overflow-x-auto px-6 py-5 text-[12px]">
          {JSON.stringify(payload, null, 2)}
        </pre>
      ) : model.isFallback ? (
        <div className="flex flex-col gap-2 px-6 py-5">
          <p className="text-secondary text-[11px] tracking-widest uppercase">
            {model.slug}
          </p>
          <p className="text-secondary text-[13px]">
            {describeBlockType(model.slug)} — 렌더러가 없어 원본 JSON으로
            세웁니다
          </p>
          <pre className="text-secondary overflow-x-auto text-[12px]">
            {JSON.stringify(payload, null, 2)}
          </pre>
        </div>
      ) : (
        <div className="bg-body p-6">
          <BlockView
            // 판을 갈아 끼우면 렌더러를 새로 세운다 — 앞 판에서 고른 인물·관계가 따라오지 않는다.
            key={viewedVersion ?? 'active'}
            model={model}
            targetsByPath={targetsByPath}
            pickMode={pickMode}
            factLink={{ animeId, blockType }}
            blockLabel={describeBlockType(blockType)}
            onCardSelect={onCardSelect}
          />
        </div>
      )}
    </section>
  )
}
