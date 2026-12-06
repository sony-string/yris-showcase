import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { Button, Dialog, DialogHeader, TextInput } from '@astryxdesign/core'
import type { CommandEnqueueRequest, CorrectionMode } from '@/api/review'
import type { CardTarget } from '@/schemas/review'
import { CorrectionConfirm } from './CorrectionConfirm'
import { CorrectionFailureNotice } from './CorrectionFailureNotice'
import { CorrectionModePicker } from './CorrectionModePicker'
import { CorrectionValueSection } from './CorrectionValueSection'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import { REVIEW_MESSAGES } from './messages'
import type { CorrectionEnqueueFailure } from './messages'
import { draftOf, useCorrectionDraft } from './use-correction-draft'

export interface CorrectionTarget {
  /** 상세가 준 그 카드의 자리. 명령에 받은 그대로 되돌려 싣는다. */
  viewPath: string
  /** 「회차별 요약 · 누락된 좌표」처럼 사람이 읽는 대상 이름. */
  label: string
  /** 그 카드가 알려 준 필드의 현재 값 — 형태 그대로다(문자열이 아니면 JSON으로 편집한다). */
  values: Record<string, unknown>
  /** 상세가 준 카드 대응 — 근원 방식 가능 여부와 같은 사실의 카드 수를 읽는다. */
  card: CardTarget
}

interface CorrectionComposerProps {
  animeId: string
  viewKey: string
  lang: string
  /** 블록 종류 — 이 뷰만 고치기를 사용자 웹의 그 블록 스키마로 미리 파싱한다. */
  blockType: string
  /** 대표 판 봉투 — 이 뷰만 고치기를 얹어 사용자 웹이 블록을 숨기는지 본다. */
  payload: unknown
  target: CorrectionTarget
  /** 이 뷰가 다음 증분 잡에서 다시 만들어질 예정 — 원천 사실 고치기 아래에 미리 알린다(막지 않음). */
  isRebuildPending: boolean
  /** 서버가 거절한 적재 — 두 단계 어디서든 창 안에 알린다. */
  failure: CorrectionEnqueueFailure | null
  /** 뒤로·방식/출처 바꿈에 실패 표시를 지운다. */
  onFailureClear: () => void
  isSubmitting: boolean
  onSubmit: (request: CommandEnqueueRequest) => void
  onClose: () => void
}

/**
 * 값 교정 전용 폼 — 프리뷰에서 카드를 지목한 다음에만 열린다.
 *
 * 방식(이 뷰만·원천 사실·카드 삭제)을 고르고, 고칠 필드는 그 카드가 알려 준 것만 나오며 새
 * 값은 지금 값에서 시작한다. 지목한 자리(`viewPath`)만 되돌려 보내고 근원 축(접기 키·사실 경로)은
 * 어느 방식에서도 싣지 않는다 — 서버가 카드 대응에서 채운다. 근원 두 방식은 범위가 넓어 페이지
 * 안 확인 단계를 한 번 더 거친다.
 *
 * 원천 사실 고치기는 언어와 무관하게 영어 원문 값에서 시작하고 영어만 받는다. 한국어 뷰에서
 * 지적하면 한국어 현재 값은 참고로만 보이고, 한국어는 다음 잡의 재번역이 따라온다.
 */
export function CorrectionComposer({
  animeId,
  viewKey,
  lang,
  blockType,
  payload,
  target,
  isRebuildPending,
  failure,
  onFailureClear,
  isSubmitting,
  onSubmit,
  onClose,
}: CorrectionComposerProps) {
  const draft = useCorrectionDraft({
    viewKey,
    lang,
    blockType,
    payload,
    target,
  })
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [pending, setPending] = useState<CommandEnqueueRequest | null>(null)
  const { mode } = draft
  const chosenSourceFoldKey =
    target.card.sources?.[draft.sourceIndex]?.foldKey ?? target.card.foldKey

  // 방식·출처를 바꾸면 지난 실패는 다른 사실의 이야기라 지운다.
  const failureScope = `${mode}:${draft.sourceIndex}`
  const lastScope = useRef(failureScope)
  useEffect(() => {
    if (lastScope.current === failureScope) return
    lastScope.current = failureScope
    onFailureClear()
  }, [failureScope, onFailureClear])

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmedReason = reason.trim()
    if (trimmedReason.length === 0) {
      setError('사유를 입력해야 합니다')
      return
    }
    const request = draft.buildRequest(trimmedReason)
    if (request === null) return
    if (mode === 'view') {
      onSubmit(request)
      return
    }
    setPending(request)
  }

  return (
    <Dialog
      isOpen
      width={560}
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 어느 쪽이든 취소다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen) onClose()
      }}
    >
      <DialogHeader title="값 교정 명령 적재" />

      {failure && (
        <CorrectionFailureNotice
          animeId={animeId}
          blockType={blockType}
          foldKey={chosenSourceFoldKey}
          failure={failure}
        />
      )}

      {pending ? (
        <CorrectionConfirm
          mode={mode}
          cardLabel={target.label}
          change={
            mode === 'source'
              ? {
                  field: draft.field,
                  current: draftOf(draft.currentValues[draft.field]),
                  next: draft.draft,
                }
              : null
          }
          episodeOrdinal={draft.chosenEpisode}
          factCardCount={target.card.factCardCount}
          reason={pending.reason}
          isSubmitting={isSubmitting}
          onBack={() => {
            setPending(null)
            onFailureClear()
          }}
          onConfirm={() => onSubmit(pending)}
        />
      ) : (
        <form onSubmit={handleSubmit} className={DIALOG_SCROLL_FRAME_CLASS}>
          <div
            role="group"
            aria-label="값 교정 입력"
            className={DIALOG_SCROLL_BODY_CLASS}
          >
            <div className="bg-muted flex flex-col gap-1 rounded-[8px] px-3 py-2.5">
              <span className="text-secondary text-[11px]">교정 대상</span>
              <b className="text-primary text-[13px]">{target.label}</b>
              <code className="text-secondary font-mono text-[11px] break-all">
                {target.viewPath}
              </code>
            </div>

            <CorrectionModePicker
              value={mode}
              blockers={draft.blockers}
              onChange={draft.changeMode}
            />

            <CorrectionValueSection target={target} draft={draft} />

            {mode === 'source' && isRebuildPending && (
              <p className="bg-muted text-secondary rounded-[8px] px-3 py-2 text-[12px]">
                {REVIEW_MESSAGES.rebuildPendingSourceNotice}
              </p>
            )}

            {/* 이 뷰만 고치기는 이름 가림 게이트를 지나지 않는다 — 근원 방식은 재물질화가 게이트를 다시 지난다. */}
            {mode === 'view' && (
              <p
                role="alert"
                className="bg-brand-coral-soft text-brand-coral rounded-[8px] px-3 py-2 text-[12px]"
              >
                {REVIEW_MESSAGES.correctionMaskingWarning}
              </p>
            )}
            <p className="bg-muted text-secondary rounded-[8px] px-3 py-2 text-[12px]">
              {REVIEW_MESSAGES.correctionQueuedNotice}
            </p>

            {/* Astryx의 isRequired는 영문 "Required"를 라벨에 붙인다 — 라벨 문구로 필수를 밝힌다. */}
            <TextInput
              label="사유 (필수)"
              value={reason}
              onChange={(next) => {
                setReason(next)
                setError(null)
              }}
              status={error ? { type: 'error', message: error } : undefined}
            />
          </div>

          <div className="flex justify-end gap-2">
            {/* Astryx Button은 `label`이 필수다 — 접근 가능 이름을 children에 맡기지 않는다. */}
            <Button variant="secondary" label="취소" onClick={onClose} />
            <Button
              type="submit"
              variant="primary"
              label={SUBMIT_LABELS[mode]}
              isLoading={isSubmitting}
              isDisabled={draft.isBlocked}
            />
          </div>
        </form>
      )}
    </Dialog>
  )
}

/** 근원 두 방식은 바로 적재하지 않고 확인 단계로 넘어간다 — 버튼 이름이 그 차이를 말한다. */
const SUBMIT_LABELS: Record<CorrectionMode, string> = {
  view: '값 교정 적재',
  source: '원천 사실 교정 확인',
  remove: '카드 삭제 확인',
}
