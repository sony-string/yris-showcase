import { useId, useState } from 'react'
import { postCharacterDecision } from '@/api/characters'
import type { CastRow, CharacterList, CharacterRow } from '@/schemas/characters'
import { TEXT_INPUT } from '../-glossary/controls'
import { AfterNote, ChoiceOption, DecisionDialog } from './DecisionDialog'
import {
  CHARACTER_MESSAGES,
  describeCastOption,
  describeCastOverlap,
  describeCastPair,
  personName,
} from './messages'
import { candidateCast, castPartners, searchCast } from './rules'

interface CastDialogProps {
  animeId: number
  row: CharacterRow
  list: CharacterList
  onClose: () => void
}

/** 「해당 없음」의 보내는 값 — 무매칭으로 고정한다(PRD SD-5). */
const NONE = 'none'

/**
 * 출연 목록 인물 지정 — 자동 대조가 찾은 후보 행을 먼저, 그다음 출연 목록 전체 찾기, 마지막에 「해당 없음」.
 * 보내는 결정은 `cast_designate` — `entityId`는 대표, `castId`는 고른 행이거나 `none`이다.
 *
 * 고른 행을 이미 짝으로 가진 다른 인물이 있으면 경고만 하고 확정은 막지 않는다(PRD SD-6). 찾기 결과에서
 * 고른 행은 검색어를 바꿔도 목록에 남긴다 — 보이지 않는 행이 골라진 채 확정되지 않게.
 */
export function CastDialog({ animeId, row, list, onClose }: CastDialogProps) {
  const groupName = useId()
  const [q, setQ] = useState('')
  const [selected, setSelected] = useState<string | null>(null)
  const candidates = candidateCast(row, list.cast)
  const candidateIds = new Set(candidates.map((castRow) => castRow.castId))
  const found = searchCast(list.cast, q).filter(
    (castRow) => !candidateIds.has(castRow.castId),
  )
  const picked = list.cast.find(
    (castRow) =>
      castRow.castId === selected &&
      !candidateIds.has(castRow.castId) &&
      !found.includes(castRow),
  )
  const shown = picked ? [picked, ...found] : found
  const partners =
    selected === null || selected === NONE
      ? []
      : castPartners(selected, row, list.characters)
  const send =
    selected === null
      ? null
      : (reason: string) =>
          postCharacterDecision(
            animeId,
            {
              commandType: 'cast_designate',
              entityId: row.rootEntityId,
              castId: selected,
            },
            reason,
          )

  function option(castRow: CastRow) {
    return (
      <ChoiceOption
        key={castRow.castId}
        name={groupName}
        label={castRow.nameFull}
        description={describeCastOption(castRow)}
        isChecked={castRow.castId === selected}
        onSelect={() => setSelected(castRow.castId)}
      />
    )
  }

  return (
    <DecisionDialog
      animeId={animeId}
      title={`출연 목록 인물 지정 — ${personName(row)}`}
      confirmLabel={CHARACTER_MESSAGES.castConfirm}
      width={600}
      send={send}
      onClose={onClose}
    >
      <p className="text-secondary text-[13px]">
        {`지금: ${describeCastPair(row, list).main}`}
      </p>
      <fieldset className="flex flex-col gap-2">
        <legend className="text-primary mb-1.5 text-[13px] font-bold">
          {CHARACTER_MESSAGES.castCandidates}
        </legend>
        {candidates.length === 0 && (
          <p className="text-secondary text-[12.5px]">
            {CHARACTER_MESSAGES.castNoCandidate}
          </p>
        )}
        {candidates.map(option)}
        <label className="flex flex-col gap-1.5 pt-1 text-[13px]">
          <span className="text-primary font-bold">
            {CHARACTER_MESSAGES.castSearch}
          </span>
          <input
            type="search"
            className={TEXT_INPUT}
            placeholder={CHARACTER_MESSAGES.castSearchPlaceholder}
            value={q}
            onChange={(event) => setQ(event.target.value)}
          />
        </label>
        {q.trim() !== '' && found.length === 0 && (
          <p className="text-secondary text-[12.5px]">
            {CHARACTER_MESSAGES.castNoResult}
          </p>
        )}
        {shown.map(option)}
        <ChoiceOption
          name={groupName}
          label={CHARACTER_MESSAGES.castNone}
          description={CHARACTER_MESSAGES.castNoneDescription}
          isChecked={selected === NONE}
          onSelect={() => setSelected(NONE)}
        />
      </fieldset>
      {partners.length > 0 && (
        <p
          role="status"
          className="border-brand-coral-soft bg-flag-surface text-flag-text rounded-[10px] border px-3.5 py-3 text-[13px]"
        >
          {describeCastOverlap(partners.map(personName))}
        </p>
      )}
      <AfterNote
        title={CHARACTER_MESSAGES.castAfterTitle}
        lines={[CHARACTER_MESSAGES.castAfter, CHARACTER_MESSAGES.castAfterKeep]}
      />
    </DecisionDialog>
  )
}
