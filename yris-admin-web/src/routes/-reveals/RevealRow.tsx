import type { RevealGroupSummary } from '@/schemas/name-reveals'
import { RevealCell } from './RevealCell'
import { RevealEditor } from './RevealEditor'
import { CORAL_CHIP, NEUTRAL_CHIP, OUTLINE_BUTTON } from './controls'
import { REVEAL_MESSAGES, formatMasked } from './messages'
import type { RowNotice } from './RevealTable'

interface RevealRowProps {
  animeId: number
  group: RevealGroupSummary
  columnCount: number
  isOpen: boolean
  notice: string | null
  onOpen: (groupRef: string | null) => void
  onDirtyChange: (dirty: boolean) => void
  onSaved: (adminEdited: number) => void
  onGone: (notice: RowNotice) => void
  onRevert: (group: RevealGroupSummary) => void
}

/** 묶음의 이름 — 한국어 이름, 없으면 영문, 둘 다 없으면 묶음 키다. */
export function groupTitle(group: RevealGroupSummary) {
  return group.nameKo ?? group.nameEn ?? group.groupKey
}

function kindChip(kind: string) {
  if (kind === 'ability') return REVEAL_MESSAGES.abilityChip
  if (kind === 'battle') return REVEAL_MESSAGES.battleChip
  return null
}

/**
 * 이름 한 줄 — 이름 · 가림 · 첫 등장 · 공개 회차 네 칸과 「수정」. 수정 칸은 이 줄 바로 아래에 펼친다.
 *
 * 직접 고친 묶음에는 「↺ 자동값으로」를, 새 표기가 붙어 직접 고친 값이 풀린 묶음에는 다시 확인 안내를
 * 공개 회차 칸에 붙인다.
 */
export function RevealRow({
  animeId,
  group,
  columnCount,
  isOpen,
  notice,
  onOpen,
  onDirtyChange,
  onSaved,
  onGone,
  onRevert,
}: RevealRowProps) {
  const title = groupTitle(group)
  const chip = kindChip(group.kind)
  const subline = [
    group.nameKo !== null ? group.nameEn : null,
    `표기 ${group.surfaceCount}개`,
  ]
    .filter(Boolean)
    .join(' · ')

  return (
    <>
      <tr
        className={`border-border border-t align-top ${isOpen ? 'bg-muted' : ''}`}
      >
        <td className="py-[14px] pr-[12px] pl-[24px]">
          <div className="flex items-center gap-2">
            <span className="text-primary text-[14px] font-bold">{title}</span>
            {chip && <span className={NEUTRAL_CHIP}>{chip}</span>}
          </div>
          <p className="text-secondary mt-[2px] text-[12px]">{subline}</p>
        </td>
        <td className="px-[12px] py-[14px] text-[13px]">
          {group.maskedCount > 0 ? (
            <span className={CORAL_CHIP}>
              {formatMasked(group.maskedCount, group.maskPending)}
            </span>
          ) : (
            <span className="text-secondary">{REVEAL_MESSAGES.none}</span>
          )}
        </td>
        <td className="text-secondary px-[12px] py-[14px] text-[13px]">
          {group.firstAppearance === null
            ? REVEAL_MESSAGES.none
            : `${group.firstAppearance}화`}
        </td>
        <td className="px-[12px] py-[14px]">
          <RevealCell group={group} title={title} onRevert={onRevert} />
        </td>
        <td className="py-[14px] pr-[24px] pl-[12px] text-right">
          {!isOpen && (
            <button
              type="button"
              className={OUTLINE_BUTTON}
              aria-label={`${title} ${REVEAL_MESSAGES.edit}`}
              onClick={() => onOpen(group.groupRef)}
            >
              {REVEAL_MESSAGES.edit}
            </button>
          )}
        </td>
      </tr>

      {notice && (
        <tr>
          <td colSpan={columnCount} className="px-[24px] pb-3">
            <p role="status" className="text-brand-coral text-[12.5px]">
              {notice}
            </p>
          </td>
        </tr>
      )}

      {isOpen && (
        <tr className="bg-muted">
          <td colSpan={columnCount} className="px-[24px] pb-5">
            <RevealEditor
              animeId={animeId}
              summary={group}
              onClose={() => onOpen(null)}
              onDirtyChange={onDirtyChange}
              onSaved={onSaved}
              onGone={onGone}
            />
          </td>
        </tr>
      )}
    </>
  )
}
