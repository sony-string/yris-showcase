import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  createScheduleSlot,
  scheduleSlotErrorOf,
  weekScheduleQueryOptions,
  type CreateScheduleSlotInput,
  type ScheduleSlotError,
} from '@/api/cowatch-schedule'
import { promptScheduleLogin } from '@/hooks/use-open-schedule-modal'
import { isInRoomOpenWindow } from '@/lib/schedule-room-watch'
import { useScheduleWatchStore } from '@/stores/schedule-watch-store'

/** 폼이 알림 줄로 보일 거절 — 로그인 필요는 로그인 창으로 보낸다. */
export type ScheduleRejection = Exclude<ScheduleSlotError, 'login'>

/**
 * 편성하기 요청 — 받아지면 편성표를 다시 받은 뒤 `onCreated`를 부른다(표로 돌아가면 새 편성이 이미 있다).
 * 방 열림 창(시작 1시간 전부터) 안의 편성이면 봇이 곧 방을 열므로 로비가 그 방을 지켜보게 한다
 * (`hooks/use-schedule-room-watch.ts` — 새로고침 없이 로비에 봇 방이 나타난다).
 * 겹침·시각 거절은 그 사이 편성표가 바뀐 것이라 편성표도 다시 받는다. 세션을 잃은 401은 로그인 창을 열고
 * 로그인 뒤 편성표로 돌아오게 한다.
 */
export function useCreateScheduleSlot(onCreated: () => void) {
  const queryClient = useQueryClient()
  const [rejection, setRejection] = useState<ScheduleRejection | null>(null)
  const refetchSchedule = () =>
    queryClient.invalidateQueries({
      queryKey: weekScheduleQueryOptions().queryKey,
    })
  const mutation = useMutation({
    mutationFn: createScheduleSlot,
    onSuccess: async (slot) => {
      if (isInRoomOpenWindow(slot.startsAt, Date.now())) {
        useScheduleWatchStore.getState().addWatch({
          slotId: slot.slotId,
          startsAt: slot.startsAt,
          kind: 'open',
        })
      }
      await refetchSchedule()
      onCreated()
    },
    onError: (error) => {
      const kind = scheduleSlotErrorOf(error)
      if (kind === 'login') {
        promptScheduleLogin()
        return
      }
      if (kind === 'slotOverlap' || kind === 'slotStartInvalid') {
        void refetchSchedule()
      }
      setRejection(kind)
    },
  })

  return {
    rejection,
    isPending: mutation.isPending,
    /** 직전 거절을 걷고 보낸다 — 같은 거절이 다시 와도 알림 줄로 포커스가 다시 간다. */
    submit: (input: CreateScheduleSlotInput) => {
      if (mutation.isPending) return
      setRejection(null)
      mutation.mutate(input)
    },
  }
}
