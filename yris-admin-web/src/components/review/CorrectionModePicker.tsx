import { RadioList, RadioListItem } from '@astryxdesign/core'
import type { CorrectionMode } from '@/api/review'
import { CORRECTION_MODES } from './correction-modes'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'

interface CorrectionModePickerProps {
  value: CorrectionMode
  /** 방식별로 고를 수 없는 이유 — `null`이면 고를 수 있다. */
  blockers: Record<CorrectionMode, string | null>
  onChange: (mode: CorrectionMode) => void
}

/** 값 교정 방식 택일 — 고를 수 없는 방식은 닫고 그 이유를 아래에 적는다. */
export function CorrectionModePicker({
  value,
  blockers,
  onChange,
}: CorrectionModePickerProps) {
  const blockedNotes = CORRECTION_MODES.flatMap((mode) => {
    const blocker = blockers[mode.value]
    return blocker === null ? [] : [`${mode.label} — ${blocker}`]
  })

  return (
    <div className="flex flex-col gap-2">
      <RadioList
        label="교정 방식"
        value={value}
        onChange={(next) => onChange(next as CorrectionMode)}
      >
        {CORRECTION_MODES.map((mode) => (
          <RadioListItem
            key={mode.value}
            value={mode.value}
            label={mode.label}
            description={mode.description}
            isDisabled={blockers[mode.value] !== null}
            className={RADIO_HIT_AREA_CLASS}
          />
        ))}
      </RadioList>
      {blockedNotes.map((note) => (
        <p key={note} className="text-secondary text-[12px]">
          {note}
        </p>
      ))}
    </div>
  )
}
