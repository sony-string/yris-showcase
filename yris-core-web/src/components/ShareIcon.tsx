import type { SVGProps } from 'react'

/**
 * 공유(상자 밖으로 나가는 화살표) — 가이드 히어로의 「공유하기」 버튼이 쓴다.
 *
 * Astryx 아이콘 레지스트리에 공유가 없어 직접 그렸다(§4 — 없는 것만 자체 제작). 옆 「오류 신고」의
 * 깃발과 같은 20 격자·획 굵기이고, 획을 `currentColor`로 두어 담는 버튼의 전경색을 따라간다.
 */
export function ShareIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 20 20"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M10 12.5V2.75M6.75 6L10 2.75L13.25 6"
        stroke="currentColor"
        strokeWidth="1.6"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <path
        d="M7 8.5H5.5C4.95 8.5 4.5 8.95 4.5 9.5V16.5C4.5 17.05 4.95 17.5 5.5 17.5H14.5C15.05 17.5 15.5 17.05 15.5 16.5V9.5C15.5 8.95 15.05 8.5 14.5 8.5H13"
        stroke="currentColor"
        strokeWidth="1.6"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
