import { Selector, TextArea } from '@astryxdesign/core'
import type { CorrectionTarget } from './CorrectionComposer'
import { SourceEpisodePicker } from './SourceEpisodePicker'
import { SourceReference } from './SourceReference'
import {
  REVIEW_MESSAGES,
  formatCorrectionAbsentFields,
  formatRemoveSiblingCards,
  formatSharedSentence,
} from './messages'
import { draftOf } from './use-correction-draft'
import type { useCorrectionDraft } from './use-correction-draft'

interface CorrectionValueSectionProps {
  target: CorrectionTarget
  draft: ReturnType<typeof useCorrectionDraft>
}

/**
 * 방식별 값 입력 영역 — 회차 사실 고르기·원문 참고·필드·새 값·형태 안내·삭제 동반 경고.
 *
 * 카드 삭제는 값을 받지 않고, 원천 사실 고치기는 영어 원문에서 시작한다. 계약이 알린 필드 중
 * 본문에 없는 것은 이름만 밝힌다 — 문자열로 눕히면 계약이 모르는 키를 심게 된다.
 */
export function CorrectionValueSection({
  target,
  draft,
}: CorrectionValueSectionProps) {
  const { mode } = draft
  const takesValue = mode !== 'remove'
  const absentFields = Object.keys(target.values).filter(
    (name) => target.values[name] === undefined,
  )

  return (
    <>
      {mode === 'source' && draft.sources && (
        <SourceEpisodePicker
          sources={draft.sources}
          value={draft.sourceIndex}
          onChange={draft.changeSource}
        />
      )}
      {draft.sharedEpisodes.length > 0 && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {formatSharedSentence(draft.sharedEpisodes)}
        </p>
      )}
      {mode === 'source' && draft.isTranslated && (
        <SourceReference
          english={draftOf(draft.originValues[draft.field])}
          korean={draftOf(target.values[draft.field])}
        />
      )}
      {takesValue && draft.fields.length > 0 && (
        <>
          <Selector
            label="고칠 필드"
            options={draft.fields.map((name) => ({
              value: name,
              label: name,
            }))}
            value={draft.field}
            onChange={draft.changeField}
          />
          <TextArea
            label="새 값"
            value={draft.draft}
            rows={draft.isJson ? 8 : 4}
            onChange={draft.changeDraft}
          />
        </>
      )}
      {mode === 'view' && absentFields.length > 0 && (
        <p className="text-secondary text-[12px]">
          {formatCorrectionAbsentFields(absentFields)}
        </p>
      )}
      {takesValue && draft.isJson && (
        <p className="bg-muted text-secondary rounded-[8px] px-3 py-2 text-[12px]">
          {REVIEW_MESSAGES.correctionJsonHint}
        </p>
      )}
      {draft.valueError && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {draft.valueError}
        </p>
      )}
      {mode === 'remove' && target.card.factCardCount > 1 && (
        <p role="alert" className="text-brand-coral text-[12px]">
          {formatRemoveSiblingCards(target.card.factCardCount)}
        </p>
      )}
    </>
  )
}
