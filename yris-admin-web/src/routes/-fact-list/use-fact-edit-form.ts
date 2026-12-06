import { useMemo, useState } from 'react'
import type { EntityNames, Fact } from '@/schemas/fact-list'
import { overlappingCommands } from './fact-command-overlap'
import {
  buildCorrectionRequest,
  dirtyItems,
  errorKeyOf,
  initialControls,
  listFormItems,
  reasonProblem,
  seedForm,
  validateDirty,
} from './fact-form-model'
import type { FieldRuleIndex } from './field-rows'

interface FactEditFormInputs {
  block: string
  /** 창을 연 때의 사실 — 시작값은 이 값에서 한 번 만든다(재조회가 입력을 덮지 않게). */
  fact: Fact
  index: FieldRuleIndex
  entityNames: EntityNames
}

/**
 * 고치기 폼 상태 — 칸 값·칸 오류·사유와, 그로부터 매번 다시 계산하는 바뀐 항목·대신할 명령.
 * 판정·조립은 순수 모델(`fact-form-model.ts`)이 하고 이 훅은 상태만 든다.
 */
export function useFactEditForm({
  block,
  fact,
  index,
  entityNames,
}: FactEditFormInputs) {
  const items = useMemo(
    () => listFormItems(block, fact, index, entityNames),
    [block, fact, index, entityNames],
  )
  const seed = useMemo(() => seedForm(items, fact), [items, fact])
  const [controls, setControls] = useState(() => initialControls(items, seed))
  const [errors, setErrors] = useState<Record<string, string>>({})
  const [reason, setReason] = useState('')
  const [reasonError, setReasonError] = useState<string | null>(null)

  const dirty = dirtyItems(items, controls, seed)
  const replaced = overlappingCommands(
    fact.pendingCommands.map((command) => ({ command, fact })),
    dirty.map((item) => ({
      scope: 'item',
      action: 'correct',
      episode: fact.episode,
      foldKey: fact.foldKey,
      path: item.path,
    })),
  )

  function setField(path: string, field: string, value: unknown) {
    setControls((previous) => ({
      ...previous,
      [path]: { ...previous[path], [field]: value },
    }))
    setErrors((previous) => {
      const key = errorKeyOf(path, field)
      if (!(key in previous)) return previous
      return Object.fromEntries(
        Object.entries(previous).filter(([other]) => other !== key),
      )
    })
  }

  function changeReason(next: string) {
    setReason(next)
    setReasonError(null)
  }

  /** 요청 — 검사에 걸리면 칸마다 사유를 세우고 null이다(요청을 보내지 않는다). */
  function buildRequest() {
    const nextErrors = validateDirty(items, dirty)
    const nextReasonError = reasonProblem(reason)
    setErrors(nextErrors)
    setReasonError(nextReasonError)
    if (Object.keys(nextErrors).length > 0 || nextReasonError) return null
    return buildCorrectionRequest(block, fact, dirty, reason)
  }

  return {
    items,
    seed,
    controls,
    errors,
    reason,
    reasonError,
    dirty,
    replaced,
    setField,
    changeReason,
    buildRequest,
  }
}

export type FactEditForm = ReturnType<typeof useFactEditForm>
