import { useId, useState } from 'react'
import { postCharacterDecision } from '@/api/characters'
import type { CharacterRow } from '@/schemas/characters'
import { AfterNote, ChoiceOption, DecisionDialog } from './DecisionDialog'
import {
  CHARACTER_MESSAGES,
  boundMembers,
  describeMergeOrigin,
  memberName,
  personName,
} from './messages'

interface UnmergeDialogProps {
  animeId: number
  row: CharacterRow
  onClose: () => void
}

/**
 * 묶음 풀기 — 떼어 낼 구성원을 고른다. 대표는 고를 수 없다(목록에 없다). 떼어 낼 인물이 하나뿐이면 미리
 * 골라 둔다 — 둘 이상이면 어드민이 직접 고른다.
 *
 * 묶여 있던 동안 들어온 사실은 대표 쪽에 남는다는 경고를 늘 보인다(PRD FR-4).
 */
export function UnmergeDialog({ animeId, row, onClose }: UnmergeDialogProps) {
  const groupName = useId()
  const members = boundMembers(row)
  const [selectedId, setSelectedId] = useState<string | null>(
    members.length === 1 ? members[0].entityId : null,
  )
  const send =
    selectedId === null
      ? null
      : (reason: string) =>
          postCharacterDecision(
            animeId,
            { commandType: 'entity_unmerge', entityId: selectedId },
            reason,
          )

  return (
    <DecisionDialog
      animeId={animeId}
      title={`묶음 풀기 — ${personName(row)}`}
      confirmLabel={CHARACTER_MESSAGES.unmergeConfirm}
      send={send}
      onClose={onClose}
    >
      <p className="text-secondary text-[13px]">
        {CHARACTER_MESSAGES.unmergeDescription}
      </p>
      <fieldset className="flex flex-col gap-2">
        <legend className="text-primary mb-1.5 text-[13px] font-bold">
          {CHARACTER_MESSAGES.unmergeMembers}
        </legend>
        {members.map((member) => (
          <ChoiceOption
            key={member.entityId}
            name={groupName}
            label={memberName(member)}
            description={`${member.entityId} · ${describeMergeOrigin(member)}`}
            isChecked={member.entityId === selectedId}
            onSelect={() => setSelectedId(member.entityId)}
          />
        ))}
      </fieldset>
      <AfterNote
        title={CHARACTER_MESSAGES.unmergeAfterTitle}
        lines={[CHARACTER_MESSAGES.unmergeAfter]}
      />
      <div
        role="note"
        className="border-brand-coral-soft bg-flag-surface flex flex-col gap-0.5 rounded-[10px] border px-3.5 py-3"
      >
        <p className="text-flag-text text-[13px] font-bold">
          {CHARACTER_MESSAGES.unmergeWarning}
        </p>
        <p className="text-primary text-[12.5px]">
          {CHARACTER_MESSAGES.unmergeWarningDetail}
        </p>
      </div>
    </DecisionDialog>
  )
}
