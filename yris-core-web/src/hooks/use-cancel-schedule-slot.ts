import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  cancelScheduleSlot,
  cancelScheduleSlotErrorOf,
  weekScheduleQueryOptions,
  type CancelScheduleSlotError,
} from '@/api/cowatch-schedule'
import { promptScheduleLogin } from '@/hooks/use-open-schedule-modal'

/** 패널이 알림 줄로 보일 거절 — 로그인 필요는 로그인 창, 없어진 편성은 편성표로 돌려보낸다. */
export type CancelRejection = 'closed' | 'unknown'

interface CancelScheduleSlotHandlers {
  /** 취소됐다 — 편성표를 다시 받은 뒤 부른다. */
  onCancelled: () => void
  /** 남의 편성·이미 없어진 편성이라는 거절 — 편성표를 다시 받은 뒤 부른다. */
  onGone: () => void
}

/**
 * 편성 취소 요청 — 받아지면 편성표를 다시 받은 뒤 `onCancelled`를 부른다(표로 돌아가면 편성이 이미 없다).
 * 방이 열렸다는 거절은 알림 줄로 보이고, 없어진(또는 남의) 편성이라는 거절은 `onGone`으로 넘긴다 — 둘 다
 * 그 사이 편성표가 바뀐 것이라 편성표를 다시 받는다. 세션을 잃은 401은 편성표 로그인 창을 연다.
 */
export function useCancelScheduleSlot({
  onCancelled,
  onGone,
}: CancelScheduleSlotHandlers) {
  const queryClient = useQueryClient()
  const [rejection, setRejection] = useState<CancelRejection | null>(null)
  const refetchSchedule = () =>
    queryClient.invalidateQueries({
      queryKey: weekScheduleQueryOptions().queryKey,
    })
  const mutation = useMutation({
    mutationFn: cancelScheduleSlot,
    onSuccess: async () => {
      await refetchSchedule()
      onCancelled()
    },
    onError: async (error) => {
      const kind: CancelScheduleSlotError = cancelScheduleSlotErrorOf(error)
      if (kind === 'login') {
        promptScheduleLogin()
        return
      }
      if (kind === 'notMine' || kind === 'notFound') {
        await refetchSchedule()
        onGone()
        return
      }
      if (kind === 'closed') void refetchSchedule()
      setRejection(kind)
    },
  })

  return {
    rejection,
    isPending: mutation.isPending,
    /** 직전 거절을 걷고 보낸다 — 같은 거절이 다시 와도 알림 줄로 포커스가 다시 간다. */
    cancel: (slotId: string) => {
      if (mutation.isPending) return
      setRejection(null)
      mutation.mutate(slotId)
    },
  }
}
