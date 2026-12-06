import { useCallback, useEffect, useRef } from 'react'
import { track } from '@/lib/analytics'

/**
 * 작품 검색의 방문 분석 — 헤더 검색창과 작품 목록 입력이 같은 `search`를 보내고 `search_from`으로
 * 갈린다. 헤더 검색은 검색어를 실어 작품 목록으로 넘어가고, 결과는 거기서 도착한다.
 */

/** 결과가 도착한 뒤 검색어가 이만큼 그대로여야 센다 — 입력 중 「진」「진격」 같은 중간 글자를 뺀다. */
export const SEARCH_SETTLE_MS = 1000

let headerSearchTerm: string | null = null

/** 헤더 검색창 제출 — 작품 목록에 도착해 처음 세는 그 검색어만 헤더 검색이다. */
export function markHeaderSearch(term: string): void {
  headerSearchTerm = term
}

function takeSearchFrom(term: string): 'header' | 'anime_list' {
  const isHeader = headerSearchTerm === term
  headerSearchTerm = null
  return isHeader ? 'header' : 'anime_list'
}

/**
 * 작품 목록에서 검색을 센다. 결과가 도착하고 검색어가 잠시 그대로일 때 한 번, 같은 화면에서 같은
 * 검색어는 다시 세지 않는다(로그인 상태가 바뀌어 같은 검색어를 다시 받아도 그대로다).
 *
 * 돌려주는 함수는 기다리는 중인 검색을 바로 보낸다 — 결과 없음을 보자마자 「작품 추가 요청」을 누르면
 * 화면을 떠나며 타이머가 취소돼 검색이 빠지기 때문이다.
 *
 * @param resultCount 지금 검색어의 결과 수 — 아직 도착하지 않았거나 이전 검색어의 결과면 `null`
 */
export function useTrackSearch(
  term: string,
  resultCount: number | null,
): () => void {
  const lastTrackedRef = useRef<string | null>(null)
  const pendingRef = useRef<(() => void) | null>(null)
  useEffect(() => {
    if (term === '' || resultCount === null) return
    if (lastTrackedRef.current === term) return
    const send = () => {
      pendingRef.current = null
      lastTrackedRef.current = term
      track('search', {
        search_term: term,
        result_count: resultCount,
        search_from: takeSearchFrom(term),
      })
    }
    pendingRef.current = send
    const timer = setTimeout(send, SEARCH_SETTLE_MS)
    return () => {
      clearTimeout(timer)
      pendingRef.current = null
    }
  }, [term, resultCount])
  return useCallback(() => pendingRef.current?.(), [])
}

/** 테스트 격리용. */
export function resetSearchAnalyticsForTest(): void {
  headerSearchTerm = null
}
