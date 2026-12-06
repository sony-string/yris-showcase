import { EpisodeInput } from './EpisodeInput'
import {
  isLineChanged,
  lineDraft,
  lineSurfaces,
  surfaceCount,
} from './editor-model'
import type { EditorLine, EditorState } from './editor-model'
import { NEUTRAL_CHIP, TEXT_BUTTON } from './controls'
import {
  REVEAL_MESSAGES,
  formatEpisode,
  formatLineHeader,
  roleLabel,
} from './messages'

interface RevealLineTableProps {
  state: EditorState
  max: number
  disabled: boolean
  onLineChange: (nameKey: string, value: number | null) => void
  onLineReset: (nameKey: string) => void
}

/**
 * 줄 표 — 한 줄 = 정책 줄 하나. 일괄이면 줄마다 「현재 → 변경」을, 표기별이면 줄마다 회차 입력을 보인다.
 * 바뀐 줄은 칠한다.
 */
export function RevealLineTable({
  state,
  max,
  disabled,
  onLineChange,
  onLineReset,
}: RevealLineTableProps) {
  return (
    <div className="border-border bg-surface overflow-hidden rounded-[10px] border">
      <table
        aria-label={REVEAL_MESSAGES.lineTable}
        className="w-full table-fixed border-collapse text-[13px]"
      >
        <thead>
          <tr className="bg-muted text-secondary text-left text-[12px]">
            <th scope="col" className="py-[9px] pr-3 pl-4 font-bold">
              {formatLineHeader(state.lines.length, surfaceCount(state.lines))}
            </th>
            <th scope="col" className="w-[136px] px-3 font-medium">
              {REVEAL_MESSAGES.columnCurrent}
            </th>
            <th scope="col" className="w-[52%] px-3 font-medium">
              {REVEAL_MESSAGES.columnChange}
            </th>
          </tr>
        </thead>
        <tbody>
          {state.lines.map((line) => (
            <LineRow
              key={line.nameKey}
              state={state}
              line={line}
              max={max}
              disabled={disabled}
              onLineChange={onLineChange}
              onLineReset={onLineReset}
            />
          ))}
        </tbody>
      </table>
    </div>
  )
}

function LineRow({
  state,
  line,
  max,
  disabled,
  onLineChange,
  onLineReset,
}: { state: EditorState; line: EditorLine } & Omit<
  RevealLineTableProps,
  'state'
>) {
  const surfaces = lineSurfaces(line)
  const isChanged = isLineChanged(state, line)
  const draft = lineDraft(state, line)

  return (
    <tr
      className={`border-border border-t ${isChanged ? 'bg-success-muted/50' : ''}`}
    >
      <th scope="row" className="py-[10px] pr-3 pl-4 text-left font-normal">
        <span className="text-primary mr-2 text-[14px]">{surfaces}</span>
        <span className={NEUTRAL_CHIP}>{roleLabel(line.role, line.kind)}</span>
      </th>
      <td className="px-3">
        <span
          className={
            line.seenRevealStart === null
              ? 'text-brand-coral font-bold'
              : 'text-primary'
          }
        >
          {formatEpisode(line.seenRevealStart)}
        </span>
        {line.justChanged && (
          <span className="bg-warning-muted text-primary ml-2 rounded-full px-[8px] py-[1px] text-[11px] font-bold">
            {REVEAL_MESSAGES.justChanged}
          </span>
        )}
      </td>
      <td className="px-3 py-[6px]">
        {state.mode === 'bulk' ? (
          isChanged &&
          draft !== undefined && (
            <span className="text-success font-bold">
              → {formatEpisode(draft)}
            </span>
          )
        ) : (
          <div className="flex items-center justify-between gap-2">
            <EpisodeInput
              label={surfaces}
              value={draft === undefined ? line.seenRevealStart : draft}
              max={max}
              fallback={line.seenRevealStart ?? 1}
              disabled={disabled}
              onChange={(value) => onLineChange(line.nameKey, value)}
            />
            {isChanged && (
              <button
                type="button"
                className={TEXT_BUTTON}
                aria-label={`${surfaces} 되돌리기`}
                disabled={disabled}
                onClick={() => onLineReset(line.nameKey)}
              >
                {REVEAL_MESSAGES.revertLine}
              </button>
            )}
          </div>
        )}
      </td>
    </tr>
  )
}
