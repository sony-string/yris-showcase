import { useEffect, useRef, useState } from 'react'
import type { RemoteMove } from './tier-live'

/** 마지막 글이 뜬 뒤 알림이 머무는 시간. */
const NOTICE_MS = 4000
/** 글 하나를 최소로 보여 주는 시간 — 몰려도 글이 이보다 빨리 바뀌지 않는다. */
const MIN_SHOW_MS = 500

/**
 * 화면 위 이동 알림의 표시 시간 — 칸은 하나이고, 뜬 동안 새 이동이 오면 글만 바꾼다. 앞 글이 `MIN_SHOW_MS`를
 * 채우기 전에 온 이동은 줄 세우지 않고 가장 최근 것만 이어서 보여 준다. 닫혀도 `move`는 남는다 — 사라지는 동안 그린다.
 */
export function useMoveNotice(remoteMove: RemoteMove | null) {
  const [move, setMove] = useState<RemoteMove | null>(null)
  const [isOpen, setIsOpen] = useState(false)
  const shownAtRef = useRef(0)

  useEffect(() => {
    if (remoteMove === null) return
    const timer = setTimeout(
      () => {
        shownAtRef.current = Date.now()
        setMove(remoteMove)
        setIsOpen(true)
      },
      Math.max(0, shownAtRef.current + MIN_SHOW_MS - Date.now()),
    )
    return () => clearTimeout(timer)
  }, [remoteMove])

  useEffect(() => {
    if (move === null) return
    const timer = setTimeout(() => setIsOpen(false), NOTICE_MS)
    return () => clearTimeout(timer)
  }, [move])

  return { move, isOpen }
}
