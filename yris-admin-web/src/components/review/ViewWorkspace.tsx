import { useCallback, useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { viewDetailQueryOptions, viewVersionsQueryOptions } from '@/api/review'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CardTarget, ReviewViewSummary } from '@/schemas/review'
import { BatchApproveModal } from './BatchApproveModal'
import { CommandComposer } from './CommandComposer'
import { ComposerLaunchRow } from './ComposerLaunchRow'
import { CorrectionComposer } from './CorrectionComposer'
import type { CorrectionTarget } from './CorrectionComposer'
import { QuarantineSection } from './QuarantineSection'
import { ReviewCard } from './ReviewCard'
import { ReviewVerdictPanel } from './ReviewVerdictPanel'
import { ViewCommandsCard } from './ViewCommandsCard'
import { ViewDetailHeader } from './ViewDetailHeader'
import { ViewPreview } from './ViewPreview'
import { VersionHistoryCard } from './VersionHistoryCard'
import {
  REVIEW_MESSAGES,
  describeCorrectionEnqueueFailure,
  formatShortcutBlocked,
} from './messages'
import type { CorrectionEnqueueFailure } from './messages'
import { factSubjectsOf } from './fact-link'
import { usePickMode } from './use-pick-mode'
import type { ShortcutAction } from './shortcut-guard'
import { useReviewShortcuts } from './use-review-shortcuts'
import { useViewActions } from './use-view-actions'
import { buildApproveBlockers, buildVerdict } from './verdict-items'
import { isCorrectionBlocked } from './correction-policy'
import { withFallbackCardTargets } from './card-targets'
import { buildPreviewModel } from './renderers/block-renderers'
import { readCardFields } from './view-path'

interface ViewWorkspaceProps {
  animeId: string
  viewKey: string
  blockType: string
  boundary: number
  /** 경계 회차의 사용자에게 보이는 번호(`S2 · 0화`). 못 만들면 `null`. */
  boundaryLabel: string | null
  lang: string
  /** 서버가 자격을 판정한 그 경계·언어의 행. 일괄 승인 대상이 곧 이 목록이다. */
  batchTargets: ReviewViewSummary[]
  areShortcutsEnabled: boolean
  onPrevBlock: () => void
  onNextBlock: () => void
}

/**
 * 선택한 뷰 하나의 작업대 — 프리뷰·검수 판단·검역·명령·판 이력.
 *
 * 뷰를 옮기면 부모가 이 컴포넌트를 새로 세운다(확인 체크·열린 폼이 다음 뷰로 따라가지 않는다).
 * 판 이력·명령 카드는 각자 조회를 들고 있어 한 영역이 실패해도 판정 조작은 그대로 산다.
 *
 * 판 이력에서 고른 판은 이 컴포넌트가 들고 프리뷰로 내린다 — 프리뷰만 그 판으로 바뀌고,
 * 검수 판단·조작 패널은 그동안에도 대표 판 기준으로 선다.
 */
export function ViewWorkspace({
  animeId,
  viewKey,
  blockType,
  boundary,
  boundaryLabel,
  lang,
  batchTargets,
  areShortcutsEnabled,
  onPrevBlock,
  onNextBlock,
}: ViewWorkspaceProps) {
  const confirm = useConfirm()
  const detailQuery = useQuery(viewDetailQueryOptions(viewKey))
  // 판 이력 카드와 같은 조회다(같은 키 = 한 번만 나간다) — 프리뷰가 대표 판 번호를 알아야 한다.
  const versionsQuery = useQuery(viewVersionsQueryOptions(viewKey))
  const [isAcknowledged, setAcknowledged] = useState(false)
  const [composerCommandType, setComposerCommandType] = useState<string | null>(
    null,
  )
  /** 프리뷰의 지목 모드 — 값 교정은 이 모드를 거쳐야만 폼이 열리고, 사실 보기는 카드에서 사실 목록으로 간다. */
  const { pickMode, setPickMode, togglePickMode } = usePickMode()
  const [correction, setCorrection] = useState<CorrectionTarget | null>(null)
  const [correctionFailure, setCorrectionFailure] =
    useState<CorrectionEnqueueFailure | null>(null)
  const [isBatchOpen, setBatchOpen] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  /** 프리뷰가 그릴 판. null이면 대표 판이다 — 판 이력에서 고른 과거 판만 번호가 든다. */
  const [viewedVersion, setViewedVersion] = useState<number | null>(null)

  const actions = useViewActions({
    animeId,
    viewKey,
    onNotice: setNotice,
    // 취소만 하면 아무도 손대지 않는 자리에 묶이므로 적재 폼이 재생성을 고른 채 이어 열린다.
    onApprovalCanceled: () => setComposerCommandType('block_regen'),
    onEnqueued: () => {
      setComposerCommandType(null)
      setCorrection(null)
    },
    // 원천 사실 고치기의 404·409는 창 안에서 사실 목록으로 안내한다 — 창 뒤 알림 줄은 가려진다.
    onEnqueueFailed: (error) => {
      if (correction)
        setCorrectionFailure(describeCorrectionEnqueueFailure(error))
      else setNotice(REVIEW_MESSAGES.commandEnqueueFailed)
    },
    onBatchSettled: () => setBatchOpen(false),
  })

  const detail = detailQuery.data
  const versions = versionsQuery.data?.items
  const activeVersion =
    versions?.find((version) => version.isActive)?.version ?? null
  const viewedVersionStatus =
    versions?.find((version) => version.version === viewedVersion)?.status ??
    null

  const verdict = useMemo(
    () => (detail ? buildVerdict(detail, lang) : null),
    [detail, lang],
  )
  // 지목 행은 대표 판 본문 기준으로 한 번 보강해 프리뷰와 입구 판정이 같은 목록을 본다.
  const cardTargets = useMemo(
    () =>
      detail
        ? withFallbackCardTargets(
            detail.cardTargets,
            detail.payload,
            buildPreviewModel(blockType, detail.payload, lang),
          )
        : [],
    [detail, blockType, lang],
  )
  const blockers = useMemo(
    () =>
      detail && verdict
        ? buildApproveBlockers(detail, verdict, isAcknowledged, lang)
        : [REVIEW_MESSAGES.viewLoadingBlocker],
    [detail, verdict, isAcknowledged, lang],
  )

  const handleApprove = useCallback(() => {
    if (blockers.length > 0) {
      setNotice(formatShortcutBlocked(blockers))
      return
    }
    actions.approve.mutate()
  }, [actions.approve, blockers])

  const handleShortcut = useCallback(
    (action: ShortcutAction) => {
      if (action === 'prevBlock') return onPrevBlock()
      if (action === 'nextBlock') return onNextBlock()
      if (action === 'compose') {
        return setComposerCommandType('block_regen')
      }
      handleApprove()
    },
    [handleApprove, onNextBlock, onPrevBlock],
  )

  useReviewShortcuts(areShortcutsEnabled, handleShortcut)

  /**
   * 판 갈아 끼우기와 지목 모드는 같이 설 수 없다 — 값 교정은 대표 판을 고치는 일이라, 과거
   * 판을 그린 화면에서 카드를 지목하면 화면에 없는 값이 폼에 실린다. 둘 중 뒤에 켠 쪽이 이긴다.
   */
  function handleViewVersion(version: number | null) {
    setViewedVersion(version)
    if (version !== null) setPickMode(null)
  }

  // 값 교정 입구를 닫는 두 경우 — 수집 블록(정본이 딴 데 있다)과 보강 뒤에도 고칠 카드가 없는 뷰
  // (카드가 하나도 없거나 렌더러가 없는 블록). 고칠 필드가 없어도 지울 수 있는 카드는 입구를 연다.
  const hasEditableCard = cardTargets.some(
    (target) => target.editableFields.length > 0 || target.removable,
  )
  // 재번역은 번역 뷰만 — 원어(EN) 판에는 지울 번역이 없어 소화기가 거부한다.
  const retranslateDisabledReason =
    lang === 'en' ? REVIEW_MESSAGES.retranslateSourceLang : null
  const correctionDisabledReason = isCorrectionBlocked(blockType)
    ? REVIEW_MESSAGES.correctionBlockedCollected
    : hasEditableCard
      ? null
      : REVIEW_MESSAGES.correctionNoTargets

  function handleTogglePicking() {
    if (correctionDisabledReason !== null) {
      setNotice(correctionDisabledReason)
      return
    }
    setViewedVersion(null)
    togglePickMode('correction')
  }

  // 사실 보기는 원천 사실을 지목할 수 있는 카드(출처 접기 키나 카드 접기 키가 있는 카드)가 있어야 연다.
  const canPickFacts = cardTargets.some(
    (target) => factSubjectsOf(target).length > 0,
  )

  function handleToggleFacts() {
    setViewedVersion(null)
    togglePickMode('facts')
  }

  function handleCardSelect(target: CardTarget, cardLabel: string) {
    if (target.editableFields.length === 0 && !target.removable) {
      setNotice(REVIEW_MESSAGES.correctionUnavailable)
      return
    }
    setPickMode(null)
    setCorrectionFailure(null)
    setCorrection({
      viewPath: target.viewPath,
      label: cardLabel,
      values: readCardFields(
        detail?.payload,
        target.viewPath,
        target.editableFields,
      ),
      card: target,
    })
  }

  async function handleCancelApproval() {
    const isConfirmed = await confirm({
      title: '승인 취소',
      description: REVIEW_MESSAGES.cancelApprovalConfirm,
      confirmLabel: '승인 취소',
      destructive: true,
    })
    if (isConfirmed) actions.cancelApproval.mutate()
  }

  return (
    <div className="flex flex-col gap-3">
      {notice && (
        <p
          role="status"
          className="border-border bg-surface text-primary rounded-lg border px-4 py-2 text-[13px]"
        >
          {notice}
        </p>
      )}

      <div className="grid items-start gap-4 lg:grid-cols-[minmax(0,1fr)_360px]">
        {detailQuery.isPending && (
          <ReviewCard title="블록 프리뷰">
            <p className="text-secondary text-[13px]">
              {REVIEW_MESSAGES.loading}
            </p>
          </ReviewCard>
        )}
        {detailQuery.isError && (
          <ReviewCard title="블록 프리뷰">
            <AreaError
              area="블록 프리뷰"
              onRetry={() => {
                void detailQuery.refetch()
              }}
            />
          </ReviewCard>
        )}
        {detail && (
          <ViewPreview
            viewKey={viewKey}
            blockType={blockType}
            boundary={boundary}
            lang={lang}
            detail={detail}
            cardTargets={cardTargets}
            viewedVersion={viewedVersion}
            viewedVersionStatus={viewedVersionStatus}
            activeVersion={activeVersion}
            animeId={animeId}
            pickMode={pickMode}
            canPickFacts={canPickFacts}
            onToggleFacts={handleToggleFacts}
            onCardSelect={handleCardSelect}
            onBackToActiveVersion={() => handleViewVersion(null)}
          />
        )}

        <div className="flex flex-col gap-4">
          {detail && verdict && (
            <>
              <ViewDetailHeader
                viewKey={viewKey}
                blockType={blockType}
                boundary={boundary}
                boundaryLabel={boundaryLabel}
                detail={detail}
              />
              <ReviewVerdictPanel
                detail={detail}
                verdict={verdict}
                blockers={blockers}
                isAcknowledged={isAcknowledged}
                boundary={boundary}
                lang={lang}
                batchCount={batchTargets.length}
                areShortcutsEnabled={areShortcutsEnabled}
                isSubmitting={actions.approve.isPending}
                onAcknowledgedChange={setAcknowledged}
                onApprove={handleApprove}
                onBatchApprove={() => setBatchOpen(true)}
                onCancelApproval={() => void handleCancelApproval()}
              />
              {detail.signals.forwardBleed && (
                <QuarantineSection
                  detail={detail}
                  isSubmitting={actions.releaseQuarantine.isPending}
                  onRelease={() => actions.releaseQuarantine.mutate()}
                  onHold={() => actions.holdQuarantine.mutate()}
                />
              )}
              <ComposerLaunchRow
                areShortcutsEnabled={areShortcutsEnabled}
                isPicking={pickMode === 'correction'}
                correctionDisabledReason={correctionDisabledReason}
                retranslateDisabledReason={retranslateDisabledReason}
                onOpen={setComposerCommandType}
                onTogglePicking={handleTogglePicking}
              />
            </>
          )}

          <ViewCommandsCard
            animeId={animeId}
            viewKey={viewKey}
            onCommandsChanged={actions.refetchAfterCommandChange}
          />
          <VersionHistoryCard
            viewKey={viewKey}
            viewedVersion={viewedVersion}
            onViewVersion={handleViewVersion}
            // 대표가 바뀌면 열람도 대표 판으로 돌아온다 — 방금 대표가 된 판을 과거 판으로 볼 일이 없다.
            onActiveVersionChanged={() => {
              setViewedVersion(null)
              actions.refetchAfterActiveVersion()
            }}
          />
        </div>
      </div>

      {composerCommandType && (
        <CommandComposer
          viewKey={viewKey}
          initialCommandType={composerCommandType}
          isSubmitting={actions.enqueue.isPending}
          onSubmit={(request) => actions.enqueue.mutate(request)}
          // 값 교정은 카드 지목이 선행한다 — 폼을 닫고 프리뷰를 지목 모드로 세운다. 값 교정은 대표
          // 판을 고치는 일이라 과거 판을 보던 중이면 프리뷰도 대표 판으로 돌린다.
          onRequestCardPick={() => {
            setComposerCommandType(null)
            setViewedVersion(null)
            setPickMode('correction')
          }}
          correctionDisabledReason={correctionDisabledReason}
          retranslateDisabledReason={retranslateDisabledReason}
          onClose={() => setComposerCommandType(null)}
        />
      )}

      {correction && (
        <CorrectionComposer
          animeId={animeId}
          viewKey={viewKey}
          lang={lang}
          blockType={blockType}
          payload={detail?.payload}
          target={correction}
          isRebuildPending={detail?.rebuildPending ?? false}
          failure={correctionFailure}
          onFailureClear={() => setCorrectionFailure(null)}
          isSubmitting={actions.enqueue.isPending}
          onSubmit={(request) => {
            setCorrectionFailure(null)
            actions.enqueue.mutate(request)
          }}
          onClose={() => {
            setCorrection(null)
            setCorrectionFailure(null)
          }}
        />
      )}

      {isBatchOpen && (
        <BatchApproveModal
          boundary={boundary}
          lang={lang}
          targets={batchTargets}
          isSubmitting={actions.batchApprove.isPending}
          onConfirm={() =>
            actions.batchApprove.mutate(
              batchTargets.map((target) => target.viewKey),
            )
          }
          onClose={() => setBatchOpen(false)}
        />
      )}
    </div>
  )
}
