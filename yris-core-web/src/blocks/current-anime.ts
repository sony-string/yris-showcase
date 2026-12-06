import { createContext } from 'react'

/**
 * 지금 그리는 가이드의 작품 ID — 블록은 자기 데이터만 받아서 어느 작품의 블록인지 모른다.
 *
 * 가이드 화면 전체가 건다. 방문 분석이 삽입곡 버튼 클릭을 작품별로 세고, 블록 칩·챗봇 부품이 그 작품의
 * 표시 회차 번호를 읽는다(`hooks/use-display-episode.ts`). 가이드 화면 밖(블록 단위 테스트·랜딩 데모)에서는
 * `null`이고, 그때는 작품 없이 세고 시즌 안 번호로 적는다.
 */
export const CurrentAnimeContext = createContext<number | null>(null)
