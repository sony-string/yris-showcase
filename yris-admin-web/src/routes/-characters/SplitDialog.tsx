import { useId, useState } from 'react'
import { postCharacterDecision } from '@/api/characters'
import type { CharacterList, CharacterRow } from '@/schemas/characters'
import { TEXT_INPUT } from '../-glossary/controls'
import { AfterNote, ChoiceOption, DecisionDialog } from './DecisionDialog'
import {
  CHARACTER_MESSAGES,
  describeSplitAfter,
  describeSplitBefore,
  describeSplitFactsNote,
  describeSplitInto,
  describeSplitRepresentativeNote,
  describeSplitStripTitle,
  memberName,
  personName,
} from './messages'
import { parseEpisodeFrom } from './rules'

interface SplitDialogProps {
  animeId: number
  row: CharacterRow
  list: CharacterList
  onClose: () => void
}

/**
 * 회차 기준 나누기 — 나눌 엔티티(무리 구성원 전부, 대표 포함)와 기준 회차(2 이상)를 고른다. 보내는 결정은
 * `entity_split` `{entityId, fromEpisode}`다(SPEC-FDH-355-split §2 화면).
 *
 * 이미 나뉜 구성원은 고를 수 없다 — 다시 나누려면 먼저 「나누기 해제」다(계약도 거절한다). 구성원이 하나뿐이면
 * 미리 골라 둔다. 대표를 고르면 그 무리의 이름 전부가 새 인물로 간다는 안내를 더한다(split §8).
 */
export function SplitDialog({ animeId, row, list, onClose }: SplitDialogProps) {
  const groupName = useId()
  const episodeId = useId()
  const [selectedId, setSelectedId] = useState<string | null>(
    row.members.length === 1 && row.members[0].split === null
      ? row.members[0].entityId
      : null,
  )
  const [episodeText, setEpisodeText] = useState('')
  const fromEpisode = parseEpisodeFrom(episodeText, 2)
  const isEpisodeInvalid = episodeText.trim() !== '' && fromEpisode === null
  const selected =
    row.members.find((member) => member.entityId === selectedId) ?? null
  const send =
    selected === null || fromEpisode === null
      ? null
      : (reason: string) =>
          postCharacterDecision(
            animeId,
            {
              commandType: 'entity_split',
              entityId: selected.entityId,
              fromEpisode,
            },
            reason,
          )

  return (
    <DecisionDialog
      animeId={animeId}
      title={`회차 기준 나누기 — ${personName(row)}`}
      confirmLabel={CHARACTER_MESSAGES.splitConfirm}
      width={640}
      send={send}
      onClose={onClose}
    >
      <p className="text-secondary text-[13px]">
        {CHARACTER_MESSAGES.splitDescription}
      </p>
      <fieldset className="flex flex-col gap-2">
        <legend className="text-primary mb-1.5 text-[13px] font-bold">
          {CHARACTER_MESSAGES.splitMembers}
        </legend>
        {row.members.map((member) => (
          <ChoiceOption
            key={member.entityId}
            name={groupName}
            label={memberName(member)}
            description={[
              member.entityId,
              member.entityId === row.rootEntityId
                ? CHARACTER_MESSAGES.splitRepresentative
                : `${personName(row)} 무리 안`,
              `이름 ${member.names.map((name) => name.surface).join(', ')}`,
              member.split === null
                ? null
                : describeSplitInto(member.split, list.characters),
            ]
              .filter((part) => part !== null)
              .join(' · ')}
            isChecked={member.entityId === selectedId}
            isDisabled={member.split !== null}
            onSelect={() => setSelectedId(member.entityId)}
          />
        ))}
      </fieldset>
      <div className="flex flex-col gap-1">
        <div className="flex flex-wrap items-center gap-2 text-[13px]">
          <label htmlFor={episodeId} className="text-primary font-bold">
            {CHARACTER_MESSAGES.splitEpisode}
          </label>
          <input
            id={episodeId}
            type="text"
            inputMode="numeric"
            aria-invalid={isEpisodeInvalid}
            className={`${TEXT_INPUT} w-[72px]`}
            value={episodeText}
            onChange={(event) => setEpisodeText(event.target.value)}
          />
          <span className="text-primary">
            {CHARACTER_MESSAGES.splitEpisodeSuffix}
          </span>
          <span className="text-secondary text-[12px]">
            {CHARACTER_MESSAGES.splitEpisodeHint}
          </span>
        </div>
        {isEpisodeInvalid && (
          <p className="text-brand-coral text-[12px]">
            {CHARACTER_MESSAGES.splitEpisodeInvalid}
          </p>
        )}
      </div>
      {selected && (
        <div className="flex flex-col gap-2">
          <p className="text-primary text-[13px] font-bold">
            {describeSplitStripTitle(
              selected.names.map((name) => name.surface),
            )}
          </p>
          <div className="border-border grid grid-cols-2 gap-1 overflow-hidden rounded-[10px] border">
            <div className="bg-muted flex flex-col gap-0.5 p-3">
              <p className="text-secondary text-[12px]">
                {describeSplitBefore(fromEpisode)}
              </p>
              <p className="text-primary text-[13px] font-bold">
                {`${personName(row)} 노드`}
              </p>
              <p className="text-secondary text-[12px]">
                {CHARACTER_MESSAGES.splitKeep}
              </p>
            </div>
            <div className="bg-brand-coral-tint flex flex-col gap-0.5 p-3">
              <p className="text-secondary text-[12px]">
                {describeSplitAfter(fromEpisode)}
              </p>
              <p className="text-primary text-[13px] font-bold">
                {`새 인물 「${memberName(selected)}」`}
              </p>
              <p className="text-secondary text-[12px]">
                {CHARACTER_MESSAGES.splitNewRow}
              </p>
            </div>
          </div>
        </div>
      )}
      <div
        role="note"
        className="border-brand-coral-soft bg-flag-surface flex flex-col gap-0.5 rounded-[10px] border px-3.5 py-3"
      >
        <p className="text-flag-text text-[13px] font-bold">
          {describeSplitFactsNote(fromEpisode)}
        </p>
        {selected?.entityId === row.rootEntityId && (
          <p className="text-primary text-[12.5px]">
            {describeSplitRepresentativeNote(fromEpisode)}
          </p>
        )}
      </div>
      <AfterNote
        title={CHARACTER_MESSAGES.splitAfterTitle}
        lines={[CHARACTER_MESSAGES.splitAfter]}
      />
    </DecisionDialog>
  )
}
