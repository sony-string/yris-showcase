import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { TIER_LIST_KEY, saveTierItemOrder } from '@/api/tier-list'
import { orderFailureText } from './messages'
import { alignOrder, moveInOrder } from './order'

function isSameOrder(a: number[], b: number[]) {
  return a.length === b.length && a.every((id, index) => id === b[index])
}

/**
 * 작품 풀 순서 옮기기(SPEC-FDH-392-admin-web §5) — 끌기·화살표가 「임시 순서」(전체 id)를 세우고 화면은
 * 그것으로 그린다. 놓거나 한 칸 옮기면 전체를 저장하고, 다시 받기가 끝나면 임시 순서를 버린다. 저장하는
 * 동안에는 옮기기를 받지 않는다 — 앞선 저장보다 뒤 저장이 먼저 닿아 순서가 거꾸로 남지 않게.
 *
 * @param serverIds 받은 작품 풀 순서
 * @param onFailure 저장 실패 문구 — 화면 배너로 간다
 */
export function useItemOrder(
  serverIds: number[],
  onFailure: (text: string) => void,
) {
  const queryClient = useQueryClient()
  const [draft, setDraft] = useState<number[] | null>(null)
  const [draggingId, setDraggingId] = useState<number | null>(null)
  const save = useMutation({
    mutationFn: saveTierItemOrder,
    onError: (error) => onFailure(orderFailureText(error)),
    onSettled: async () => {
      await queryClient.invalidateQueries({ queryKey: TIER_LIST_KEY })
      setDraft(null)
    },
  })

  const order = draft === null ? serverIds : alignOrder(draft, serverIds)
  const isLocked = save.isPending

  function commit(next: number[]) {
    if (isSameOrder(next, serverIds)) {
      setDraft(null)
      return
    }
    setDraft(next)
    save.mutate(next)
  }

  return {
    order,
    draggingId,
    isLocked,
    startDrag(id: number) {
      if (isLocked) return
      setDraggingId(id)
      setDraft(order)
    },
    /** 끌고 있는 행이 보이는 행 `index` 자리를 지나갔다 — 그 자리로 곧바로 끼운다. */
    dragOver(visibleIds: number[], index: number) {
      if (draggingId === null || visibleIds[index] === draggingId) return
      setDraft(moveInOrder(order, visibleIds, draggingId, index))
    },
    endDrag() {
      if (draggingId === null) return
      setDraggingId(null)
      commit(order)
    },
    step(visibleIds: number[], id: number, toIndex: number) {
      if (isLocked) return
      commit(moveInOrder(order, visibleIds, id, toIndex))
    },
  }
}
