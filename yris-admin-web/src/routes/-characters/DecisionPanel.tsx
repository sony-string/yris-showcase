import type {
  CharacterList,
  CharacterRow,
  PendingDecision,
} from '@/schemas/characters'
import { OUTLINE_BUTTON } from '../-glossary/controls'
import type { OpenDialog } from './DialogHost'
import {
  CHARACTER_MESSAGES,
  DECISION_CARDS,
  describeDigestFailureLine,
  describePendingMeta,
  describePendingTitle,
  formatPanelIntro,
  formatPanelLabel,
  memberName,
  personName,
} from './messages'
import { cardBlockers, pendingOf } from './rules'
import type { DecisionCard } from './rules'

interface DecisionPanelProps {
  row: CharacterRow
  list: CharacterList
  onOpenDialog: (dialog: OpenDialog) => void
}

const CARD_ORDER: DecisionCard[] = [
  'merge',
  'unmerge',
  'cast',
  'portrait',
  'split',
]

/**
 * 결정 패널 — 결정 카드 다섯과 그 행의 반영 대기 줄.
 *
 * 닫힌 카드는 누를 수 없고 설명 자리에 닫힌 이유를 적는다. 지금 걸린 사람 값이 있는 카드에는 반대 결정
 * 단추를 함께 둔다 — 출연 목록 지정의 「지정 해제」와, 나뉜 구성원마다의 「나누기 해제」다. 묶기의 반대는
 * 「묶음 풀기」 카드이고, 초상의 반대는 그 대화 상자의 「자동」이다(identity-ui §3.3 반대 열 · split §2 화면).
 */
export function DecisionPanel({ row, list, onOpenDialog }: DecisionPanelProps) {
  const name = personName(row)
  const blockers = cardBlockers(row, list.castAvailable)
  const pending = pendingOf(row, list.cast)

  const splitMembers = row.members.filter((member) => member.split !== null)

  function open(kind: Exclude<OpenDialog['kind'], 'cancel' | 'splitClear'>) {
    onOpenDialog({ kind, rootEntityId: row.rootEntityId })
  }

  return (
    <div
      role="group"
      aria-label={formatPanelLabel(name)}
      className="border-brand-coral-soft bg-surface flex flex-col gap-3 rounded-[10px] border p-4"
    >
      <p className="text-secondary text-[13px]">{formatPanelIntro(name)}</p>
      <div className="grid grid-cols-5 gap-[10px]">
        {CARD_ORDER.map((card) => (
          <div key={card} className="flex flex-col items-start gap-2">
            <button
              type="button"
              disabled={blockers[card] !== null}
              className="border-border bg-surface disabled:bg-muted flex min-h-[84px] w-full flex-col gap-1 rounded-[10px] border p-3 text-left disabled:cursor-not-allowed"
              onClick={() => open(card)}
            >
              <span className="text-primary text-[14px] font-bold">
                {DECISION_CARDS[card].title}
              </span>
              <span className="text-secondary text-[12px]">
                {blockers[card] ?? DECISION_CARDS[card].description}
              </span>
            </button>
            {card === 'cast' && row.castDesignation !== null && (
              <button
                type="button"
                className={OUTLINE_BUTTON}
                onClick={() => open('castClear')}
              >
                {CHARACTER_MESSAGES.castClear}
              </button>
            )}
            {card === 'split' &&
              splitMembers.map((member) => (
                <button
                  key={member.entityId}
                  type="button"
                  className={OUTLINE_BUTTON}
                  onClick={() =>
                    onOpenDialog({
                      kind: 'splitClear',
                      rootEntityId: row.rootEntityId,
                      entityId: member.entityId,
                    })
                  }
                >
                  {`${CHARACTER_MESSAGES.splitClear} — ${memberName(member)}`}
                </button>
              ))}
          </div>
        ))}
      </div>
      {pending.length > 0 && (
        <PendingLines
          decisions={pending}
          list={list}
          onCancel={(decision) =>
            onOpenDialog({
              kind: 'cancel',
              rootEntityId: row.rootEntityId,
              decision,
            })
          }
        />
      )}
    </div>
  )
}

/** 반영 대기 줄 — 「반영 대기 · 결정 → 값」 · 행위자 · 시각 · 사유 · 소화 실패 · 「취소」(SPEC §3.4). */
function PendingLines({
  decisions,
  list,
  onCancel,
}: {
  decisions: PendingDecision[]
  list: CharacterList
  onCancel: (decision: PendingDecision) => void
}) {
  return (
    <ul
      aria-label={CHARACTER_MESSAGES.pendingList}
      className="flex flex-col gap-2"
    >
      {decisions.map((decision) => {
        const title = describePendingTitle(decision, list)
        return (
          <li
            key={decision.commandId}
            className="bg-brand-coral-tint flex flex-wrap items-center justify-between gap-3 rounded-[8px] px-3 py-2.5"
          >
            <div className="flex min-w-0 flex-col gap-0.5">
              <p className="text-primary text-[13px] font-bold">{title}</p>
              <p className="text-secondary text-[12px]">
                {describePendingMeta(decision)}
              </p>
              {decision.lastDigestFailure !== null && (
                <p className="text-error text-[12px] font-bold">
                  {describeDigestFailureLine(decision.lastDigestFailure)}
                </p>
              )}
            </div>
            <button
              type="button"
              className={OUTLINE_BUTTON}
              aria-label={`${title} ${CHARACTER_MESSAGES.cancel}`}
              onClick={() => onCancel(decision)}
            >
              {CHARACTER_MESSAGES.cancel}
            </button>
          </li>
        )
      })}
    </ul>
  )
}
