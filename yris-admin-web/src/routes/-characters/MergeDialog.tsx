import { useId, useState } from 'react'
import { postCharacterDecision } from '@/api/characters'
import type { CharacterList, CharacterRow } from '@/schemas/characters'
import { TEXT_INPUT } from '../-glossary/controls'
import { AfterNote, ChoiceOption, DecisionDialog } from './DecisionDialog'
import {
  CHARACTER_MESSAGES,
  describeCastPair,
  describeMergeAfter,
  describePortraitReveal,
  nameLines,
  personName,
} from './messages'
import { mergeCandidates } from './rules'

interface MergeDialogProps {
  animeId: number
  row: CharacterRow
  list: CharacterList
  onClose: () => void
}

/**
 * 같은 사람으로 묶기 — 다른 인물 행을 찾아 고르면 두 인물을 나란히 보이고, 연 행이 대표(남는 노드)다.
 * 「대표 바꾸기」로 둘을 뒤바꾼다. 보내는 결정은 `entity_merge` — `entityId`가 합쳐질 쪽 대표, `into`가 남는
 * 쪽 대표다.
 */
export function MergeDialog({ animeId, row, list, onClose }: MergeDialogProps) {
  const groupName = useId()
  const [q, setQ] = useState('')
  const [chosenId, setChosenId] = useState<string | null>(null)
  const [isSwapped, setIsSwapped] = useState(false)
  const found = mergeCandidates(row, list.characters, q)
  const chosen =
    list.characters.find((other) => other.rootEntityId === chosenId) ?? null
  const pair =
    chosen === null
      ? null
      : isSwapped
        ? { absorbed: row, kept: chosen }
        : { absorbed: chosen, kept: row }
  const send =
    pair === null
      ? null
      : (reason: string) =>
          postCharacterDecision(
            animeId,
            {
              commandType: 'entity_merge',
              entityId: pair.absorbed.rootEntityId,
              into: pair.kept.rootEntityId,
            },
            reason,
          )

  return (
    <DecisionDialog
      animeId={animeId}
      title={CHARACTER_MESSAGES.mergeTitle}
      confirmLabel={CHARACTER_MESSAGES.mergeConfirm}
      width={720}
      send={send}
      onClose={onClose}
    >
      <p className="text-secondary text-[13px]">
        {CHARACTER_MESSAGES.mergeDescription}
      </p>
      <label className="flex flex-col gap-1.5 text-[13px]">
        <span className="text-primary font-bold">
          {CHARACTER_MESSAGES.mergeSearch}
        </span>
        <input
          type="search"
          className={TEXT_INPUT}
          placeholder={CHARACTER_MESSAGES.mergeSearchPlaceholder}
          value={q}
          onChange={(event) => setQ(event.target.value)}
        />
      </label>
      {q.trim() !== '' && found.length === 0 && (
        <p className="text-secondary text-[12.5px]">
          {CHARACTER_MESSAGES.mergeNoResult}
        </p>
      )}
      {found.length > 0 && (
        <fieldset className="flex flex-col gap-2">
          <legend className="text-primary mb-1.5 text-[13px] font-bold">
            {CHARACTER_MESSAGES.mergeResults}
          </legend>
          {found.map((other) => (
            <ChoiceOption
              key={other.rootEntityId}
              name={groupName}
              label={personName(other)}
              description={other.rootEntityId}
              isChecked={other.rootEntityId === chosenId}
              onSelect={() => setChosenId(other.rootEntityId)}
            />
          ))}
        </fieldset>
      )}
      {pair && (
        <>
          <div className="grid grid-cols-[minmax(0,1fr)_44px_minmax(0,1fr)] gap-2.5">
            <PersonSummary
              heading={CHARACTER_MESSAGES.mergeAbsorbed}
              row={pair.absorbed}
              list={list}
            />
            <div className="flex items-center justify-center">
              <button
                type="button"
                aria-label={CHARACTER_MESSAGES.mergeSwap}
                title={CHARACTER_MESSAGES.mergeSwap}
                className="border-border bg-surface text-primary flex h-[44px] w-[44px] items-center justify-center rounded-full border text-[18px]"
                onClick={() => setIsSwapped((current) => !current)}
              >
                ⇄
              </button>
            </div>
            <PersonSummary
              heading={CHARACTER_MESSAGES.mergeKept}
              row={pair.kept}
              list={list}
              isKept
            />
          </div>
          <AfterNote
            title={CHARACTER_MESSAGES.mergeAfterTitle}
            lines={[
              describeMergeAfter(personName(pair.kept)),
              CHARACTER_MESSAGES.mergeAfterLock,
            ]}
          />
        </>
      )}
    </DecisionDialog>
  )
}

/** 나란히 놓는 한쪽 — 이름 · 출연 목록 짝 · 초상 · 사실 수(US-2 수용기준 2). */
function PersonSummary({
  heading,
  row,
  list,
  isKept = false,
}: {
  heading: string
  row: CharacterRow
  list: CharacterList
  isKept?: boolean
}) {
  const castPair = describeCastPair(row, list)
  const facts = [
    {
      label: '이름',
      value: nameLines(row)
        .map((line) => line.surface)
        .join(' · '),
    },
    {
      label: '출연 목록 짝',
      value:
        castPair.sub === null
          ? castPair.main
          : `${castPair.main} — ${castPair.sub}`,
    },
    { label: '초상', value: describePortraitReveal(row).main },
    { label: '사실', value: `${row.factCount}건` },
  ]

  return (
    <section
      aria-label={heading}
      className={`flex flex-col gap-1 rounded-[10px] p-3.5 text-[13px] ${isKept ? 'border-brand-coral border-2' : 'border-border border'}`}
    >
      <p
        className={`text-[12px] font-bold ${isKept ? 'text-brand-coral' : 'text-secondary'}`}
      >
        {heading}
      </p>
      <p className="text-primary text-[15px] font-bold">{personName(row)}</p>
      <p className="text-secondary font-mono text-[12px] break-all">
        {row.rootEntityId}
      </p>
      <dl className="mt-1.5 flex flex-col gap-0.5">
        {facts.map((fact) => (
          <div key={fact.label} className="flex gap-1.5">
            <dt className="text-primary shrink-0 font-bold">{fact.label}</dt>
            <dd className="text-primary">{fact.value}</dd>
          </div>
        ))}
      </dl>
    </section>
  )
}
