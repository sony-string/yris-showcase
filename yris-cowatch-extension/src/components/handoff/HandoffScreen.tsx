import type { ReactNode } from 'react'
import { PolicyLinks } from '@/components/PolicyLinks'

interface HandoffScreenProps {
  /** 화면 코드(Figma FDH-234) — 골격 화면 자리와 같은 영역 이름이다. */
  code: string
  /**
   * 가운데 모은 화면(P00) — `flex-1`로 패널 본문 높이를 채운 `color/background/surface` 바탕에 내용을
   * 가로·세로 가운데로 모은다. 내용이 패널보다 길면 위에서부터 그리고 본문이 스크롤된다(flex 항목은 내용
   * 높이 밑으로 줄지 않는다). 기본은 왼쪽 위부터 쌓는 틀이다(P24·P25·P26·입장 결과).
   */
  centered?: boolean
  children: ReactNode
}

/** 인계 화면들의 본문 틀 — 문구 한두 줄과 버튼 하나, 맨 끝에 이용약관 · 개인정보처리방침 링크 줄. */
export function HandoffScreen({
  code,
  centered = false,
  children,
}: HandoffScreenProps) {
  const layout = centered
    ? 'bg-surface flex-1 items-center justify-center'
    : 'items-start'

  return (
    <section aria-label={code} className={`flex flex-col gap-4 p-6 ${layout}`}>
      {children}
      <PolicyLinks />
    </section>
  )
}
