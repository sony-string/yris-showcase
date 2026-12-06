import type { SVGProps } from 'react'

/**
 * 신고 깃발 — 가이드 히어로의 「오류 신고」 버튼이 쓴다.
 *
 * Astryx 아이콘 레지스트리에 깃발이 없어 직접 그렸다(§4 — 없는 것만 자체 제작). 획을
 * `currentColor`로 두어 담는 버튼의 전경색을 따라간다.
 */
export function FlagIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 20 20"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M4.5 18V3"
        stroke="currentColor"
        strokeWidth="1.6"
        strokeLinecap="round"
      />
      <path
        d="M4.5 3.5H15L12.5 7.5L15 11.5H4.5"
        stroke="currentColor"
        strokeWidth="1.6"
        strokeLinejoin="round"
      />
    </svg>
  )
}
