import { memo, useId, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { Badge } from '@astryxdesign/core/Badge'
import { Button } from '@astryxdesign/core/Button'
import { describeBlockType } from '@/components/review/block-types'
import type {
  EntityNames,
  FactPendingCommand,
  FactSubject,
} from '@/schemas/fact-list'
import { FactCard } from './FactCard'
import type { FactCardContext } from './FactCard'
import { PendingMarkers } from './PendingMarkers'
import { describeFactKind } from './fact-display'

interface SubjectGroupProps extends FactCardContext {
  subject: FactSubject
  entityNames: EntityNames
  /** 주소에 대상이 있으면 처음부터 펼친다. */
  isInitiallyOpen: boolean
  /** 「모두 펼치기/접기」를 누른 마지막 값 — 누를 때마다 `seq`가 올라 묶음마다의 펼침을 덮는다. */
  bulk: BulkToggle | null
}

export interface BulkToggle {
  open: boolean
  seq: number
}

/** 대상 안 사실 순서 — (회차, 저장 키, 순번). 서버 순서를 믿되 화면이 한 번 더 고정한다. */
function sortedFacts(subject: FactSubject) {
  return [...subject.facts].sort(
    (a, b) =>
      a.episode - b.episode ||
      a.foldKey.localeCompare(b.foldKey) ||
      a.ordinal - b.ordinal,
  )
}

/** 대상 전체 명령 — 사실마다 실려 오므로 명령 번호로 모아 머리에 한 번만. */
function subjectCommandsOf(subject: FactSubject) {
  const byId = new Map<string, FactPendingCommand>()
  for (const fact of subject.facts) {
    for (const command of fact.pendingCommands) {
      if (command.scope === 'subject') byId.set(command.commandId, command)
    }
  }
  return [...byId.values()]
}

function pendingCountOf(subject: FactSubject) {
  return new Set(
    subject.facts.flatMap((fact) =>
      fact.pendingCommands.map((command) => command.commandId),
    ),
  ).size
}

/**
 * 대상 묶음 — 머리(블록·이름·건수·회차 흐름·위험·대기·합쳐진 키)와 펼침. 필드 행은 펼친 묶음에서만
 * 만든다 — 접힌 묶음은 머리만 그려 1,500 사실 규모에서도 DOM이 대상 수만큼만 는다.
 */
export const SubjectGroup = memo(function SubjectGroup({
  subject,
  entityNames,
  isInitiallyOpen,
  bulk,
  ...context
}: SubjectGroupProps) {
  // 한꺼번에 펼친 뒤 더 불러온 묶음도 같은 상태로 연다.
  const [isOpen, setIsOpen] = useState(bulk?.open ?? isInitiallyOpen)
  const [appliedSeq, setAppliedSeq] = useState(bulk?.seq ?? 0)
  if (bulk !== null && bulk.seq !== appliedSeq) {
    setAppliedSeq(bulk.seq)
    setIsOpen(bulk.open)
  }
  const bodyId = useId()
  const facts = sortedFacts(subject)
  const name = subject.labelKo
    ? `${subject.labelEn} (${subject.labelKo})`
    : subject.labelEn
  const flow = facts
    .map((fact) => `${fact.episode}화 ${describeFactKind(fact.kind)}`)
    .join(' → ')
  const pendingCount = pendingCountOf(subject)
  const subjectCommands = subjectCommandsOf(subject)
  const toggleName = `${subject.labelEn} 사실 ${facts.length}건 ${isOpen ? '접기' : '펼치기'}`

  return (
    <section
      aria-label={`${subject.labelEn} 대상`}
      className="border-border bg-surface flex flex-col gap-3 rounded-lg border px-[18px] py-4"
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <Badge variant="neutral" label={describeBlockType(subject.block)} />
          <h2 className="text-primary text-[16px] font-bold">
            {name}{' '}
            <span className="text-secondary text-[13px]">{facts.length}건</span>
          </h2>
          {subject.hasRisk && <Badge variant="error" label="위험" />}
          {pendingCount > 0 && (
            <Badge variant="warning" label={`대기 ${pendingCount}`} />
          )}
          {subject.foldKeys.length > 1 && (
            <Badge
              variant="neutral"
              label={`합쳐진 키 ${subject.foldKeys.length}개`}
            />
          )}
        </div>
        <div className="flex items-center gap-2">
          <Link
            to="/anime/$animeId/facts"
            params={{ animeId: String(context.animeId) }}
            search={{ block: subject.block, subject: [subject.subjectKey] }}
            aria-label={`${subject.labelEn} 대상만 보기`}
            className="text-brand-coral text-[12.5px] font-bold"
          >
            이 대상만 보기
          </Link>
          <Button
            variant="secondary"
            size="sm"
            label={isOpen ? '접기' : '펼치기'}
            aria-label={toggleName}
            aria-expanded={isOpen}
            aria-controls={bodyId}
            onClick={() => setIsOpen((previous) => !previous)}
          />
        </div>
      </div>
      <p className="text-secondary text-[12.5px]">{flow}</p>
      <PendingMarkers
        commands={subjectCommands}
        accountId={context.accountId}
        targetOf={() => subject.labelEn}
        onCancel={(command, label) =>
          context.onAction({ kind: 'cancel', subject, command, label })
        }
      />
      {isOpen && (
        <div id={bodyId} className="flex flex-col gap-3">
          {facts.map((fact) => (
            <FactCard
              key={`${fact.episode}:${fact.foldKey}:${fact.ordinal}`}
              subject={subject}
              fact={fact}
              entityNames={entityNames}
              {...context}
            />
          ))}
        </div>
      )}
    </section>
  )
})
