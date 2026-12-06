import { useInfiniteQuery } from '@tanstack/react-query'
import { factListQueryOptions } from '@/api/fact-list'
import { CancelReasonModal } from '@/components/review/CancelReasonModal'
import { describeCommandCancelFailure } from '@/components/review/messages'
import { ApiError } from '@/lib/fetch-client'
import type {
  FactCorrectionRequest,
  FactPage,
  FactRemovalRequest,
} from '@/schemas/fact-list'
import { FactEditDialog } from './FactEditDialog'
import { FactRemoveDialog } from './FactRemoveDialog'
import type { FactAction } from './FactCard'
import { ruleKeyOf, schemaPathOf } from './field-rows'
import type { FieldRuleIndex } from './field-rows'
import {
  FACT_LIST_MESSAGES,
  describeFactCommandFailure,
  factCommandResultNotice,
} from './messages'
import type { FactCommandFailure } from './messages'
import type { FactSearch } from './search-schema'
import { useFactCommands } from './use-fact-commands'

interface FactActionDialogsProps {
  animeId: number
  search: FactSearch
  action: FactAction | null
  index: FieldRuleIndex
  accountId: string | null
  onClose: () => void
  /** 페이지 알림 줄 — 창을 닫은 뒤 결과를 알린다. */
  onNotice: (notice: string | null) => void
}

/** 그 대상이 든 쪽 — 이름·필수 블록 수는 쪽마다 실려 온다. */
function pageOf(pages: readonly FactPage[] | undefined, action: FactAction) {
  return pages?.find((page) =>
    page.subjects.some(
      (subject) =>
        subject.block === action.subject.block &&
        subject.subjectKey === action.subject.subjectKey,
    ),
  )
}

/** 항목 배열 이름표 — 하한 안내 문장에 쓴다(`characters.0` → 「인물」). */
function arrayLabelOf(index: FieldRuleIndex, block: string, itemPath: string) {
  const segments = itemPath.split('.')
  if (segments.length < 2) return null
  const field = segments[segments.length - 2]
  const parent = segments.slice(0, -2).join('.')
  return (
    index.get(ruleKeyOf(block, schemaPathOf(parent), field))?.labelKo ?? null
  )
}

/**
 * 사실 목록의 창 — 카드·묶음이 올린 조작 하나에 창 하나. 쓰기 결과에 따라 창을 닫거나 머물고,
 * 그 대상을 다시 받는다(쓰기 훅의 재조회 지도).
 */
export function FactActionDialogs({
  animeId,
  search,
  action,
  index,
  accountId,
  onClose,
  onNotice,
}: FactActionDialogsProps) {
  const { correct, remove, cancel, refreshAfterWrite } = useFactCommands(
    animeId,
    search,
  )
  const list = useInfiniteQuery(factListQueryOptions(animeId, search))

  if (action === null || action.kind === 'refresh') return null
  const page = pageOf(list.data?.pages, action)
  const subject = action.subject

  /** 실패를 창의 할 일로 옮긴다 — 닫기면 창을 닫고 알림 줄에, 아니면 창 안에 남긴다. */
  async function settleFailure(error: unknown, op: 'correct' | 'remove') {
    const failure = describeFactCommandFailure(
      error instanceof ApiError ? error.type : null,
      op,
    )
    if (failure.refreshesSubject) {
      void refreshAfterWrite(subject, { rules: failure.refreshesRules })
    }
    if (failure.effect === 'close') {
      onClose()
      onNotice(failure.message)
    }
    return failure
  }

  async function submitCorrection(
    request: FactCorrectionRequest,
  ): Promise<FactCommandFailure | null> {
    try {
      const result = await correct.mutateAsync(request)
      onClose()
      onNotice(factCommandResultNotice(result))
      void refreshAfterWrite(subject)
      return null
    } catch (error) {
      return settleFailure(error, 'correct')
    }
  }

  async function submitRemoval(
    request: FactRemovalRequest,
  ): Promise<FactCommandFailure | null> {
    try {
      const result = await remove.mutateAsync(request)
      onClose()
      onNotice(factCommandResultNotice(result))
      void refreshAfterWrite(subject)
      return null
    } catch (error) {
      return settleFailure(error, 'remove')
    }
  }

  if (action.kind === 'edit') {
    return (
      <FactEditDialog
        subject={subject}
        fact={action.fact}
        entityNames={page?.entityNames ?? {}}
        index={index}
        accountId={accountId}
        isSubmitting={correct.isPending}
        onSubmit={submitCorrection}
        onClose={onClose}
      />
    )
  }

  if (action.kind === 'remove') {
    // 다시 받아 끼운 뒤에는 새 사실로 막힘을 다시 판정한다(하한 경합 뒤 항목 단위가 꺼진다).
    const live =
      page?.subjects
        .find((candidate) => candidate.subjectKey === subject.subjectKey)
        ?.facts.find(
          (fact) =>
            fact.episode === action.fact.episode &&
            fact.foldKey === action.fact.foldKey &&
            fact.ordinal === action.fact.ordinal,
        ) ?? action.fact
    return (
      <FactRemoveDialog
        animeId={animeId}
        search={search}
        subject={subject}
        fact={live}
        item={action.item}
        arrayLabel={
          action.item
            ? arrayLabelOf(index, subject.block, action.item.path)
            : null
        }
        requiredBlockFacts={page?.requiredBlockFacts ?? {}}
        accountId={accountId}
        isSubmitting={remove.isPending}
        onSubmit={submitRemoval}
        onClose={onClose}
      />
    )
  }

  return (
    <CancelReasonModal
      title={FACT_LIST_MESSAGES.cancelTitle}
      description={`${action.label} — ${FACT_LIST_MESSAGES.cancelDescription}`}
      isSubmitting={cancel.isPending}
      onSubmit={(reason) =>
        cancel.mutate(
          { commandId: action.command.commandId, reason },
          {
            onSuccess: () => onNotice(FACT_LIST_MESSAGES.cancelDone),
            onError: (error) => onNotice(describeCommandCancelFailure(error)),
            // 성공이든 409(이미 소화)든 그 대상과 대기 수를 다시 읽는다.
            onSettled: () => {
              onClose()
              void refreshAfterWrite(subject)
            },
          },
        )
      }
      onClose={onClose}
    />
  )
}
