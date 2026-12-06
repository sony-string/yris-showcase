import { useId, useState } from 'react'
import { postCharacterDecision } from '@/api/characters'
import type { CharacterList, CharacterRow } from '@/schemas/characters'
import { TEXT_INPUT } from '../-glossary/controls'
import { AfterNote, ChoiceOption, DecisionDialog } from './DecisionDialog'
import { PortraitImage } from './PortraitImage'
import { CHARACTER_MESSAGES, describeUsedBy, personName } from './messages'
import {
  currentPortraitValue,
  isTargetFromPendingDesignation,
  parseEpisodeFrom,
  portraitDecision,
} from './rules'
import type { PortraitChoice } from './rules'

interface PortraitDialogProps {
  animeId: number
  row: CharacterRow
  list: CharacterList
  /** 초상 대상 그림의 AniList id — 카드가 열렸다는 것은 이 값이 있다는 뜻이다. */
  target: string
  onClose: () => void
}

/**
 * 초상 공개 회차 — 자동 · 「N화부터 보임」 · 「안 보임」 셋 중 하나. 지금 사람 값(출연 행의 `revealFrom` ·
 * `hidden`)이 처음 선택이고, 바꾸지 않으면 확정이 꺼진다. 사람 값이 있을 때 「자동」을 고르면 그것이 곧 해제다.
 *
 * 경계별 붙음 띠는 그리지 않는다 — 조회가 경계별 노드 자료를 주지 않는다.
 */
export function PortraitDialog({
  animeId,
  row,
  list,
  target,
  onClose,
}: PortraitDialogProps) {
  const groupName = useId()
  const castRow = list.cast.find((candidate) => candidate.castId === target)
  const current = currentPortraitValue(castRow)
  const [choice, setChoice] = useState<PortraitChoice>(current.choice)
  const [episodeText, setEpisodeText] = useState(
    current.revealFrom === null ? '' : String(current.revealFrom),
  )
  const decision = portraitDecision(target, current, choice, episodeText)
  const isEpisodeInvalid =
    choice === 'from' && parseEpisodeFrom(episodeText, 1) === null
  const send =
    decision === null
      ? null
      : (reason: string) => postCharacterDecision(animeId, decision, reason)
  const pictureName = castRow?.nameFull ?? target

  return (
    <DecisionDialog
      animeId={animeId}
      title={`초상 공개 회차 — ${pictureName} 행 그림`}
      confirmLabel={CHARACTER_MESSAGES.portraitConfirm}
      width={600}
      send={send}
      onClose={onClose}
    >
      <div className="flex items-start gap-4">
        <PortraitImage
          url={castRow?.portraitUrl ?? null}
          alt={`${pictureName} 행 그림`}
          size={88}
        />
        <div className="text-secondary flex flex-col gap-1 text-[13px]">
          {castRow?.identitySuspect && (
            <p>{CHARACTER_MESSAGES.portraitSuspect}</p>
          )}
          <p>
            {describeUsedBy(
              personName(row),
              isTargetFromPendingDesignation(row),
            )}
          </p>
        </div>
      </div>
      <fieldset className="flex flex-col gap-2">
        <legend className="text-primary mb-1.5 text-[13px] font-bold">
          {CHARACTER_MESSAGES.portraitChoices}
        </legend>
        <ChoiceOption
          name={groupName}
          label={CHARACTER_MESSAGES.portraitAuto}
          description={CHARACTER_MESSAGES.portraitAutoDescription}
          isChecked={choice === 'auto'}
          onSelect={() => setChoice('auto')}
        />
        <ChoiceOption
          name={groupName}
          label={CHARACTER_MESSAGES.portraitFrom}
          isChecked={choice === 'from'}
          onSelect={() => setChoice('from')}
        >
          {choice === 'from' && (
            <div className="flex flex-col gap-1 pl-[26px]">
              <div className="flex items-center gap-2 text-[13px]">
                <input
                  type="text"
                  inputMode="numeric"
                  aria-label={CHARACTER_MESSAGES.portraitEpisode}
                  aria-invalid={isEpisodeInvalid}
                  className={`${TEXT_INPUT} w-[72px]`}
                  value={episodeText}
                  onChange={(event) => setEpisodeText(event.target.value)}
                />
                <span className="text-primary">
                  {CHARACTER_MESSAGES.portraitEpisodeSuffix}
                </span>
              </div>
              {isEpisodeInvalid && (
                <p className="text-brand-coral text-[12px]">
                  {CHARACTER_MESSAGES.portraitEpisodeInvalid}
                </p>
              )}
            </div>
          )}
        </ChoiceOption>
        <ChoiceOption
          name={groupName}
          label={CHARACTER_MESSAGES.portraitHide}
          description={CHARACTER_MESSAGES.portraitHideDescription}
          isChecked={choice === 'hidden'}
          onSelect={() => setChoice('hidden')}
        />
      </fieldset>
      {decision === null && !isEpisodeInvalid && (
        <p className="text-secondary text-[12px]">
          {CHARACTER_MESSAGES.portraitUnchanged}
        </p>
      )}
      <AfterNote
        lines={[
          CHARACTER_MESSAGES.portraitNoteNode,
          CHARACTER_MESSAGES.portraitNoteKeep,
        ]}
      />
    </DecisionDialog>
  )
}
