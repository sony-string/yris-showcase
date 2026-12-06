import type { MouseEvent } from 'react'

/**
 * 행·카드 전체 누르기가 펼침을 바꿀 때인가 — 안의 단추·링크를 눌렀거나 글자를 고르던 중이면 아니다
 * (SPEC §2 턴 자세히 보기). 키보드 경로는 ▾ 단추가 따로 맡는다.
 */
export function isToggleClick(event: MouseEvent<HTMLElement>) {
  const target = event.target as HTMLElement
  if (target.closest('a, button, input, select, textarea')) return false
  return (window.getSelection()?.toString() ?? '') === ''
}
