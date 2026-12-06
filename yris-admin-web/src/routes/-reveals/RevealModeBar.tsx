import {
  SegmentedControl,
  SegmentedControlItem,
} from '@astryxdesign/core/SegmentedControl'
import { EpisodeInput } from './EpisodeInput'
import { bulkValue, hasModeToggle } from './editor-model'
import type { EditorMode, EditorState } from './editor-model'
import { REVEAL_MESSAGES } from './messages'

interface RevealModeBarProps {
  state: EditorState
  max: number
  fallback: number
  disabled: boolean
  onModeChange: (mode: EditorMode) => void
  onBulkChange: (value: number | null) => void
}

/**
 * 수정 칸 머리 — 「일괄 | 표기별」 전환과, 일괄이면 공개 회차 입력 하나. 줄이 하나면 전환을 숨기고 입력만
 * 둔다.
 */
export function RevealModeBar({
  state,
  max,
  fallback,
  disabled,
  onModeChange,
  onBulkChange,
}: RevealModeBarProps) {
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-4">
        {hasModeToggle(state) && (
          <SegmentedControl
            label={REVEAL_MESSAGES.modeGroup}
            value={state.mode}
            isDisabled={disabled}
            onChange={(value) =>
              onModeChange(value === 'perLine' ? 'perLine' : 'bulk')
            }
          >
            <SegmentedControlItem
              value="bulk"
              label={REVEAL_MESSAGES.modeBulk}
            />
            <SegmentedControlItem
              value="perLine"
              label={REVEAL_MESSAGES.modePerLine}
            />
          </SegmentedControl>
        )}
        {state.mode === 'bulk' ? (
          <div className="flex flex-wrap items-center gap-3">
            <span className="text-primary text-[13px] font-bold">
              {REVEAL_MESSAGES.bulkLabel}
            </span>
            <EpisodeInput
              label={REVEAL_MESSAGES.modeBulk}
              value={bulkValue(state)}
              max={max}
              fallback={fallback}
              disabled={disabled}
              onChange={onBulkChange}
            />
          </div>
        ) : (
          <p className="text-secondary text-[13px]">
            {REVEAL_MESSAGES.modePerLineHint}
          </p>
        )}
      </div>
      {state.mode === 'bulk' && state.bulkOverrides && (
        <p role="status" className="text-warning text-[12.5px] font-bold">
          {REVEAL_MESSAGES.bulkWarning}
        </p>
      )}
    </div>
  )
}
