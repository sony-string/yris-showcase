import { useEffect, useState } from 'react'
import { getRouteApi } from '@tanstack/react-router'

const boardRoute = getRouteApi('/event/tierlists/$boardId')

/** 주소에 올리기까지 기다리는 시간 — 목록 검색과 같다. */
const DEBOUNCE_MS = 300

export interface TierSearchQuery {
  /** 검색칸의 지금 값 — 한글 조합 중인 글자까지 들어 있어 이 값으로 바로 거른다. */
  value: string
  setValue: (value: string) => void
  setIsComposing: (isComposing: boolean) => void
}

/**
 * 미선정 칸 검색어(SPEC-FDH-392-board-web §2 「미선정 칸 검색」). 거르기는 검색칸 값으로 바로 하고, 주소 쿼리 `q`는
 * 입력이 300ms 멈추고 한글 조합 중이 아닐 때 따라 적는다. 주소가 밖에서 바뀌면(뒤로 가기 등) 검색칸을 맞춘다.
 */
export function useTierSearchQuery(): TierSearchQuery {
  const { q = '' } = boardRoute.useSearch()
  const navigate = boardRoute.useNavigate()
  const [value, setValue] = useState(q)
  const [isComposing, setIsComposing] = useState(false)
  const [prevQ, setPrevQ] = useState(q)
  const committed = value.trim().normalize('NFC')
  if (q !== prevQ) {
    setPrevQ(q)
    if (q !== committed) setValue(q)
  }

  useEffect(() => {
    if (isComposing || committed === q) return
    const timer = setTimeout(() => {
      void navigate({
        search: (prev) => ({
          ...prev,
          q: committed === '' ? undefined : committed,
        }),
        replace: true,
      })
    }, DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [isComposing, committed, q, navigate])

  return { value, setValue, setIsComposing }
}
