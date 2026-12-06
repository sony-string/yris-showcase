import { memo, useCallback, useMemo, useState } from 'react'
import { Button } from '@astryxdesign/core/Button'
import { describeBlockType } from '@/components/review/block-types'
import type {
  EntityNames,
  Fact,
  FactPendingCommand,
  FactRemovalUnit,
  FactSubject,
} from '@/schemas/fact-list'
import { FactEvidencePanel } from './FactEvidencePanel'
import { FactFieldList } from './FactFieldList'
import { FactUsage } from './FactUsage'
import { PendingMarkers } from './PendingMarkers'
import { FactCardHead } from './FactCardHead'
import { blockedKeyReason, itemMarkersOf } from './fact-display'
import { buildFieldRows, itemTitlesOf } from './field-rows'
import type { FieldItem, FieldRuleIndex } from './field-rows'
import { FACT_LIST_MESSAGES } from './messages'

/** 카드·묶음이 화면에 올리는 조작 — 창은 페이지가 하나만 띄운다. */
export type FactAction =
  | { kind: 'edit'; subject: FactSubject; fact: Fact }
  | {
      kind: 'remove'
      subject: FactSubject
      fact: Fact
      unit: Extract<FactRemovalUnit, 'item' | 'fact'>
      item: { path: string; title: string } | null
    }
  | {
      kind: 'cancel'
      subject: FactSubject
      command: FactPendingCommand
      label: string
    }
  | { kind: 'refresh'; subject: FactSubject }

export interface FactCardContext {
  animeId: number
  index: FieldRuleIndex
  /** 필드 규칙을 못 읽었으면 고치기를 끈다(이름표·값 종류를 모른다). */
  isRulesUnavailable: boolean
  accountId: string | null
  onAction: (action: FactAction) => void
}

interface FactCardProps extends FactCardContext {
  subject: FactSubject
  fact: Fact
  entityNames: EntityNames
}

/** 반복 단추 이름의 앞머리 — 회차·대상, 같은 키 사실은 순번까지. */
export function factNameOf(subject: FactSubject, fact: Fact) {
  const base = `${fact.episode}화 ${subject.labelEn}`
  return fact.sameKeyCount > 1 ? `${base} ${fact.ordinal}번` : base
}

/**
 * 사실 카드 — 머리(회차·종류·정사/외전·기원), 어긋난 위험만, 막힌 키 사유, 필드 목록, 쓰인 뷰,
 * 대기 표시, 조작(고치기·지우기·근거 보기). 끈 단추 옆에는 사유를 글로 보인다.
 */
export const FactCard = memo(function FactCard({
  animeId,
  subject,
  fact,
  entityNames,
  index,
  isRulesUnavailable,
  accountId,
  onAction,
}: FactCardProps) {
  const [isEvidenceOpen, setIsEvidenceOpen] = useState(false)
  const rows = useMemo(
    () => buildFieldRows(subject.block, fact.payload, index, entityNames),
    [subject.block, fact.payload, index, entityNames],
  )
  const titles = useMemo(() => itemTitlesOf(rows), [rows])
  const markers = useMemo(
    () =>
      itemMarkersOf(fact.pendingCommands, subject.block, index, entityNames),
    [fact.pendingCommands, subject.block, index, entityNames],
  )
  const handleFactChanged = useCallback(
    () => onAction({ kind: 'refresh', subject }),
    [onAction, subject],
  )

  const factName = factNameOf(subject, fact)
  const blockName = describeBlockType(subject.block)
  const keyReason = blockedKeyReason(fact)
  const editBlockedReason =
    keyReason ?? (isRulesUnavailable ? FACT_LIST_MESSAGES.rulesFailed : null)
  const isRematch = !fact.removable.subject
  const factCommands = fact.pendingCommands.filter(
    (command) => command.scope !== 'subject',
  )

  function targetOf(command: FactPendingCommand) {
    const title =
      command.scope === 'item' && command.factPath
        ? titles.get(command.factPath)
        : undefined
    return title ? `${factName} · ${title}` : factName
  }

  function handleItemRemove(item: FieldItem) {
    onAction({
      kind: 'remove',
      subject,
      fact,
      unit: 'item',
      item: { path: item.path, title: item.title },
    })
  }

  const sameKeySuffix = fact.sameKeyCount > 1 ? ` · 순번 ${fact.ordinal}` : ''

  return (
    <article
      aria-label={`${fact.episode}화 · ${blockName} · ${subject.labelEn} 사실${sameKeySuffix}`}
      className="border-border bg-surface flex flex-col gap-3 rounded-lg border px-[18px] py-4"
    >
      <FactCardHead fact={fact} />

      {keyReason && (
        <p className="text-brand-coral text-[12.5px] font-bold">{keyReason}</p>
      )}

      <FactFieldList
        rows={rows}
        markers={markers}
        itemRemoval={{
          episode: fact.episode,
          isDisabled: isRematch,
          onRemove: handleItemRemove,
        }}
      />

      <FactUsage
        animeId={animeId}
        block={subject.block}
        fact={fact}
        factName={factName}
      />

      <PendingMarkers
        commands={factCommands}
        accountId={accountId}
        targetOf={targetOf}
        onCancel={(command, label) =>
          onAction({ kind: 'cancel', subject, command, label })
        }
      />

      <div className="flex flex-wrap items-center gap-2">
        <Button
          variant="secondary"
          size="sm"
          label="고치기"
          aria-label={`${factName} 고치기`}
          isDisabled={editBlockedReason !== null}
          onClick={() => onAction({ kind: 'edit', subject, fact })}
        />
        <Button
          variant="secondary"
          size="sm"
          label="지우기"
          aria-label={`${factName} 사실 지우기`}
          isDisabled={isRematch}
          onClick={() =>
            onAction({
              kind: 'remove',
              subject,
              fact,
              unit: 'fact',
              item: null,
            })
          }
        />
        <Button
          variant="secondary"
          size="sm"
          label={isEvidenceOpen ? '근거 접기' : '근거 보기'}
          aria-label={`${factName} 근거 ${isEvidenceOpen ? '접기' : '보기'}`}
          aria-expanded={isEvidenceOpen}
          onClick={() => setIsEvidenceOpen((previous) => !previous)}
        />
        {editBlockedReason && !keyReason && (
          <span className="text-secondary text-[12px]">
            {editBlockedReason}
          </span>
        )}
      </div>

      {isEvidenceOpen && (
        <FactEvidencePanel
          animeId={animeId}
          block={subject.block}
          fact={fact}
          factName={factName}
          onFactChanged={handleFactChanged}
        />
      )}
    </article>
  )
})
