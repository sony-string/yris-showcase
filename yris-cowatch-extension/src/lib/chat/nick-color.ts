import type { CSSProperties } from 'react'

/**
 * 닉네임 색 — 이름 해시 색상(h), 라이트 42%·38% · 다크 50%·72%(Figma `FDH237/MessageRow` 설명). 메시지 행 ·
 * 프로필 메뉴 · 신고 대상 상자 · 차단 대상 카드가 같은 색을 쓴다.
 */
export function nickStyle(name: string): CSSProperties {
  const h = [...name].reduce((acc, c) => (acc * 31 + c.charCodeAt(0)) % 360, 7)
  return { color: `light-dark(hsl(${h} 42% 38%), hsl(${h} 50% 72%))` }
}
