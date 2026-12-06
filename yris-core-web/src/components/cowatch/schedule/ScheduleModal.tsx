import { useId, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { weekScheduleQueryOptions } from '@/api/cowatch-schedule'
import { useCloseCowatchModal } from '@/hooks/use-close-cowatch-modal'
import { useMinuteNow } from '@/hooks/use-minute-now'
import { ensureScheduleMember } from '@/hooks/use-open-schedule-modal'
import { CowatchDialog } from '../CowatchModalFrame'
import { ScheduleBoard, type ScheduleBoardNotice } from './ScheduleBoard'
import { ScheduleSlotForm } from './ScheduleSlotForm'
import { ScheduleSlotPanel } from './ScheduleSlotPanel'

/** 주간 표는 넓게, 폼·내 편성은 방 만들기와 같은 폭이다. 좁은 화면은 Dialog가 90vw로 줄인다. */
const BOARD_WIDTH = 960
const FORM_WIDTH = 560

type ScheduleView =
  | {
      kind: 'board'
      /** 처음 보일 시각 — 폼에서 돌아오면 고른 칸, 내 편성에서 돌아오면 그 편성의 시작. */
      focusStart: number | null
      /** 포커스를 돌려줄 내 편성 블록 — 내 편성에서 그냥 돌아왔을 때만. */
      focusSlotId: string | null
      notice: ScheduleBoardNotice | null
    }
  | { kind: 'form'; startsAt: number }
  | { kind: 'slot'; slotId: string }

function boardView(
  focusStart: number | null,
  notice: ScheduleBoardNotice | null = null,
  focusSlotId: string | null = null,
): ScheduleView {
  return { kind: 'board', focusStart, focusSlotId, notice }
}

const FIRST_VIEW = boardView(null)

/**
 * 편성표 모달(`/cowatch?schedule=1`) — 이번 주 편성표, 편성하기 폼, 내 편성 화면을 한 Dialog 안에서 오간다.
 * 보기는 비회원도 되고, 빈 칸을 누르면 회원만 폼으로 넘어간다(비회원은 로그인 창). 폼에서 돌아오면 고른
 * 칸을 다시 보이고, 편성했으면 「편성했어요」를 띄운다. 내 편성 블록을 누르면 내 편성 화면으로 넘어가고,
 * 취소하면 「편성을 취소했어요」를 띄운다. 「지금」은 30초마다 다시 읽어 지난 칸이 회색이 된다.
 *
 * 머리(빨간 부제·큰 제목·아이콘 버튼)는 세 화면이 각자 그리고, 모달 이름은 그 제목이다. 내 편성 화면은
 * 편성표의 그 편성을 읽는다 — 다시 받은 편성표에 없으면 편성표로 그린다.
 */
export function ScheduleModal() {
  const titleId = useId()
  const onClose = useCloseCowatchModal()
  const query = useQuery(weekScheduleQueryOptions())
  const now = useMinuteNow()
  const [view, setView] = useState<ScheduleView>(FIRST_VIEW)
  const slot =
    view.kind === 'slot'
      ? query.data?.slots.find((candidate) => candidate.slotId === view.slotId)
      : undefined
  const isNarrow =
    (view.kind === 'form' && query.data !== undefined) || slot !== undefined

  async function handlePickCell(cellStart: number) {
    if (await ensureScheduleMember()) {
      setView({ kind: 'form', startsAt: cellStart })
    }
  }

  function renderView() {
    if (view.kind === 'form' && query.data !== undefined) {
      return (
        <ScheduleSlotForm
          titleId={titleId}
          startsAt={view.startsAt}
          slots={query.data.slots}
          onBack={() => setView(boardView(view.startsAt))}
          onCreated={() => setView(boardView(view.startsAt, 'created'))}
          onClose={onClose}
        />
      )
    }
    if (slot !== undefined) {
      const slotStart = Date.parse(slot.startsAt)
      return (
        <ScheduleSlotPanel
          titleId={titleId}
          slot={slot}
          now={now}
          onBack={() => setView(boardView(slotStart, null, slot.slotId))}
          onCancelled={() => setView(boardView(slotStart, 'cancelled'))}
          onGone={() => setView(boardView(slotStart, 'gone'))}
          onClose={onClose}
        />
      )
    }
    return (
      <ScheduleBoard
        titleId={titleId}
        query={query}
        now={now}
        focusStart={view.kind === 'board' ? view.focusStart : null}
        focusSlotId={view.kind === 'board' ? view.focusSlotId : null}
        notice={view.kind === 'board' ? view.notice : null}
        onPickCell={(cellStart) => void handlePickCell(cellStart)}
        onOpenSlot={(slotId) => setView({ kind: 'slot', slotId })}
        onClose={onClose}
      />
    )
  }

  return (
    <CowatchDialog
      labelledBy={titleId}
      width={isNarrow ? FORM_WIDTH : BOARD_WIDTH}
      onClose={onClose}
    >
      {renderView()}
    </CowatchDialog>
  )
}
