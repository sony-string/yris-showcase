import {
  cancelCharacterDecision,
  postCharacterDecision,
} from '@/api/characters'
import type {
  CharacterList,
  CharacterRow,
  PendingDecision,
} from '@/schemas/characters'
import { CastDialog } from './CastDialog'
import { DecisionDialog } from './DecisionDialog'
import { MergeDialog } from './MergeDialog'
import { PortraitDialog } from './PortraitDialog'
import { SplitDialog } from './SplitDialog'
import { UnmergeDialog } from './UnmergeDialog'
import {
  CHARACTER_MESSAGES,
  castName,
  describeCancelNotice,
  describePendingTitle,
  describeSplitInto,
  memberName,
  personName,
} from './messages'
import { portraitTarget } from './rules'

/** 열린 대화 상자 — 종류와 대상 행. 취소는 거둘 결정을, 나누기 해제는 그 구성원을 함께 든다. */
export type OpenDialog =
  | {
      kind: 'merge' | 'unmerge' | 'cast' | 'castClear' | 'portrait' | 'split'
      rootEntityId: string
    }
  | { kind: 'splitClear'; rootEntityId: string; entityId: string }
  | { kind: 'cancel'; rootEntityId: string; decision: PendingDecision }

interface DialogHostProps {
  animeId: number
  list: CharacterList
  dialog: OpenDialog
  onClose: () => void
}

/**
 * 열린 대화 상자를 지금 목록의 행에 붙여 그린다 — 대상 행은 늘 다시 읽은 값이다. 그 행이 목록에서
 * 사라졌으면(다른 어드민의 묶기가 반영됨) 그리지 않는다.
 */
export function DialogHost({
  animeId,
  list,
  dialog,
  onClose,
}: DialogHostProps) {
  const row = list.characters.find(
    (candidate) => candidate.rootEntityId === dialog.rootEntityId,
  )
  if (!row) return null

  switch (dialog.kind) {
    case 'merge':
      return (
        <MergeDialog
          animeId={animeId}
          row={row}
          list={list}
          onClose={onClose}
        />
      )
    case 'unmerge':
      return <UnmergeDialog animeId={animeId} row={row} onClose={onClose} />
    case 'cast':
      return (
        <CastDialog animeId={animeId} row={row} list={list} onClose={onClose} />
      )
    case 'portrait': {
      const target = portraitTarget(row)
      return target === null ? null : (
        <PortraitDialog
          animeId={animeId}
          row={row}
          list={list}
          target={target}
          onClose={onClose}
        />
      )
    }
    case 'split':
      return (
        <SplitDialog
          animeId={animeId}
          row={row}
          list={list}
          onClose={onClose}
        />
      )
    case 'splitClear':
      return (
        <SplitClearDialog
          animeId={animeId}
          row={row}
          list={list}
          entityId={dialog.entityId}
          onClose={onClose}
        />
      )
    case 'castClear':
      return (
        <CastClearDialog
          animeId={animeId}
          row={row}
          list={list}
          onClose={onClose}
        />
      )
    case 'cancel':
      return (
        <CancelDialog
          animeId={animeId}
          list={list}
          decision={dialog.decision}
          onClose={onClose}
        />
      )
  }
}

/** 지정 해제 — 사람이 정한 짝을 풀고 자동 대조로 돌린다(`cast_designate_clear`). */
function CastClearDialog({
  animeId,
  row,
  list,
  onClose,
}: {
  animeId: number
  row: CharacterRow
  list: CharacterList
  onClose: () => void
}) {
  const designation = row.castDesignation
  const current =
    designation === null || designation === 'none'
      ? CHARACTER_MESSAGES.castNone
      : `${castName(designation, list.cast)} 행`

  return (
    <DecisionDialog
      animeId={animeId}
      title={`출연 목록 지정 해제 — ${personName(row)}`}
      confirmLabel={CHARACTER_MESSAGES.castClearConfirm}
      send={(reason) =>
        postCharacterDecision(
          animeId,
          { commandType: 'cast_designate_clear', entityId: row.rootEntityId },
          reason,
        )
      }
      onClose={onClose}
    >
      <p className="text-primary text-[13px] font-bold">{`지금 지정: ${current}`}</p>
      <p className="text-secondary text-[13px]">
        {CHARACTER_MESSAGES.castClearBody}
      </p>
    </DecisionDialog>
  )
}

/**
 * 나누기 해제 — 규칙을 지우고 새 인물을 이 구성원으로 다시 묶는다(`entity_split_clear`, split §2 소화). 다시 읽은
 * 목록에서 그 구성원의 규칙이 사라졌으면 그리지 않는다.
 */
function SplitClearDialog({
  animeId,
  row,
  list,
  entityId,
  onClose,
}: {
  animeId: number
  row: CharacterRow
  list: CharacterList
  entityId: string
  onClose: () => void
}) {
  const member = row.members.find(
    (candidate) => candidate.entityId === entityId,
  )
  if (!member?.split) return null

  return (
    <DecisionDialog
      animeId={animeId}
      title={`나누기 해제 — ${memberName(member)}`}
      confirmLabel={CHARACTER_MESSAGES.splitClearConfirm}
      send={(reason) =>
        postCharacterDecision(
          animeId,
          { commandType: 'entity_split_clear', entityId },
          reason,
        )
      }
      onClose={onClose}
    >
      <p className="text-primary text-[13px] font-bold">
        {`지금: ${describeSplitInto(member.split, list.characters)}`}
      </p>
      <p className="text-secondary text-[13px]">
        {CHARACTER_MESSAGES.splitClearBody}
      </p>
    </DecisionDialog>
  )
}

/** 반영 대기 결정 취소 — 반영 전에만 거둘 수 있고, 이미 반영됐으면 반대 결정을 안내한다(PRD SD-3). */
function CancelDialog({
  animeId,
  list,
  decision,
  onClose,
}: {
  animeId: number
  list: CharacterList
  decision: PendingDecision
  onClose: () => void
}) {
  return (
    <DecisionDialog
      animeId={animeId}
      title={CHARACTER_MESSAGES.cancelTitle}
      confirmLabel={CHARACTER_MESSAGES.cancelConfirm}
      closeLabel={CHARACTER_MESSAGES.cancelBack}
      send={(reason) =>
        cancelCharacterDecision(animeId, decision.commandId, reason)
      }
      canceledType={decision.commandType}
      onClose={onClose}
    >
      <p className="text-primary text-[13px] font-bold">
        {describePendingTitle(decision, list)}
      </p>
      <p className="text-secondary text-[13px]">
        {describeCancelNotice(decision.commandType)}
      </p>
    </DecisionDialog>
  )
}
