import type { CharacterList, CharacterRow } from '@/schemas/characters'
import { OUTLINE_BUTTON, SOLID_BUTTON } from '../-glossary/controls'
import { DecisionPanel } from './DecisionPanel'
import type { OpenDialog } from './DialogHost'
import { PortraitImage, PortraitPlaceholder } from './PortraitImage'
import {
  CHARACTER_MESSAGES,
  SIGNAL_NAMES,
  boundMembers,
  describeCastPair,
  describeMergeOrigin,
  describePortraitReveal,
  describeSplitInto,
  describeSplitSource,
  formatPendingChip,
  memberName,
  nameLines,
  personName,
} from './messages'
import type { CellLines } from './messages'
import { pendingOf, signalsOf } from './rules'

interface CharacterTableRowProps {
  row: CharacterRow
  list: CharacterList
  columnCount: number
  isOpen: boolean
  onToggle: () => void
  onOpenDialog: (dialog: OpenDialog) => void
}

const CELL = 'px-[12px] py-[14px] text-[13px]'
const MONO = 'text-secondary mt-[2px] font-mono text-[12px] break-all'
/** 나누기 줄 — 「14화부터 나뉨 → 사테라」 · 「사테라에서 14화부터 나뉜 인물」(split §2 화면). */
const SPLIT_LINE = 'text-brand-coral mt-[2px] text-[12px] font-bold'
const SIGNAL_CHIP =
  'border-brand-coral-soft bg-flag-surface text-flag-text rounded-full border px-[10px] py-[2px] text-[12px] whitespace-nowrap'
const PENDING_CHIP =
  'bg-brand-coral-tint text-brand-coral rounded-full px-[10px] py-[2px] text-[12px] font-bold whitespace-nowrap'

/**
 * 인물 한 행 — 여덟 칸(SPEC §3.2)과 「결정」. 결정 패널은 이 행 바로 아래에 펼친다.
 */
export function CharacterTableRow({
  row,
  list,
  columnCount,
  isOpen,
  onToggle,
  onOpenDialog,
}: CharacterTableRowProps) {
  const name = personName(row)
  const representative = row.members.find(
    (member) => member.entityId === row.rootEntityId,
  )
  const toggleLabel = isOpen
    ? CHARACTER_MESSAGES.closeDecide
    : CHARACTER_MESSAGES.decide

  return (
    <>
      <tr
        className={`border-border border-t align-top ${isOpen ? 'bg-muted' : ''}`}
      >
        <td className="py-[14px] pr-[12px] pl-[20px]">
          <PortraitThumb row={row} name={name} />
        </td>
        <td className={CELL}>
          <p className="text-primary text-[14px] font-bold">{name}</p>
          <p className={MONO}>{row.rootEntityId}</p>
          {representative?.split && (
            <p className={SPLIT_LINE}>
              {describeSplitInto(representative.split, list.characters)}
            </p>
          )}
          {row.splitSource && (
            <p className={SPLIT_LINE}>
              {describeSplitSource(row.splitSource, list.characters)}
            </p>
          )}
        </td>
        <td className={CELL}>
          <ul className="flex flex-col gap-[2px]">
            {nameLines(row).map((line) => (
              <li key={line.key} className="text-primary">
                {line.surface}
                {line.detail !== '' && (
                  <span className="text-secondary"> · {line.detail}</span>
                )}
              </li>
            ))}
          </ul>
        </td>
        <td className={CELL}>
          <MemberList row={row} characters={list.characters} />
        </td>
        <td className={CELL}>
          <TwoLines lines={describeCastPair(row, list)} />
        </td>
        <td className={CELL}>
          <TwoLines lines={describePortraitReveal(row)} />
        </td>
        <td className={CELL}>
          <SignalCell
            row={row}
            pendingCount={pendingOf(row, list.cast).length}
          />
        </td>
        <td className="py-[14px] pr-[20px] pl-[12px] text-right">
          <button
            type="button"
            aria-expanded={isOpen}
            aria-label={`${name} ${toggleLabel}`}
            className={isOpen ? SOLID_BUTTON : OUTLINE_BUTTON}
            onClick={onToggle}
          >
            {toggleLabel}
          </button>
        </td>
      </tr>

      {isOpen && (
        <tr className="bg-muted">
          <td colSpan={columnCount} className="px-[20px] pb-5">
            <DecisionPanel row={row} list={list} onOpenDialog={onOpenDialog} />
          </td>
        </tr>
      )}
    </>
  )
}

/**
 * 초상 칸 — 공개 회차가 있고 숨김이 아니면 그림, 아니면 점선 칸에 「숨김」(그림은 있는데 안 붙음) 또는
 * 「없음」. 그림 주소가 없거나(서버가 못 만듦) 깨지면 「없음」으로 대신한다.
 */
function PortraitThumb({ row, name }: { row: CharacterRow; name: string }) {
  const { portrait } = row
  if (
    portrait !== null &&
    portrait.revealEpisode !== null &&
    !portrait.hidden
  ) {
    return <PortraitImage url={portrait.url} alt={`${name} 초상`} size={44} />
  }
  return (
    <PortraitPlaceholder
      label={
        portrait?.url == null
          ? CHARACTER_MESSAGES.portraitNone
          : CHARACTER_MESSAGES.portraitHidden
      }
      size={44}
    />
  )
}

/** 함께 묶인 인물 — 대표가 아닌 구성원마다 이름 · 엔티티 id · 묶은 쪽(· 잠김) · 나뉨. */
function MemberList({
  row,
  characters,
}: {
  row: CharacterRow
  characters: CharacterRow[]
}) {
  const members = boundMembers(row)
  if (members.length === 0) {
    return <span className="text-secondary">{CHARACTER_MESSAGES.none}</span>
  }
  return (
    <ul className="flex flex-col gap-2">
      {members.map((member) => (
        <li key={member.entityId}>
          <p className="text-primary">{memberName(member)}</p>
          <p className={MONO}>{member.entityId}</p>
          <p className="text-secondary mt-[2px] text-[12px]">
            {describeMergeOrigin(member)}
          </p>
          {member.split && (
            <p className={SPLIT_LINE}>
              {describeSplitInto(member.split, characters)}
            </p>
          )}
        </li>
      ))}
    </ul>
  )
}

/** 큰 줄 + 작은 줄 칸 — 출연 목록 짝 · 초상 공개. */
function TwoLines({ lines }: { lines: CellLines }) {
  return (
    <>
      <p
        className={
          lines.isFlagged ? 'text-flag-text font-bold' : 'text-primary'
        }
      >
        {lines.main}
      </p>
      {lines.sub !== null && (
        <p className="text-secondary mt-[2px] text-[12px]">{lines.sub}</p>
      )}
    </>
  )
}

/** 신호 칸 — 걸린 신호 칩 · 반영 대기 수 칩, 정합 의심 사유는 칩 아래 글줄로. 아무것도 없으면 「없음」. */
function SignalCell({
  row,
  pendingCount,
}: {
  row: CharacterRow
  pendingCount: number
}) {
  const kinds = signalsOf(row)
  if (kinds.length === 0 && pendingCount === 0) {
    return <span className="text-secondary">{CHARACTER_MESSAGES.noSignal}</span>
  }
  return (
    <div className="flex flex-col gap-1">
      <div className="flex flex-wrap gap-[6px]">
        {kinds.map((kind) => (
          <span key={kind} className={SIGNAL_CHIP}>
            {SIGNAL_NAMES[kind]}
          </span>
        ))}
        {pendingCount > 0 && (
          <span className={PENDING_CHIP}>
            {formatPendingChip(pendingCount)}
          </span>
        )}
      </div>
      {row.signals.suspicionReasons.map((reason) => (
        <p key={reason} className="text-secondary text-[12px]">
          {reason}
        </p>
      ))}
    </div>
  )
}
