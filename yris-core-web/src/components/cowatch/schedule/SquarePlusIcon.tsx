import type { SVGProps } from 'react'

/**
 * Figma 「icon/편성하기 (+)」(337v2 N1) — 둥근 네모 안의 +, 선 1.6. 벡터 내보내기가 아니라 그 모양대로
 * 그렸다. 선은 `currentColor`라 담는 버튼의 글자색을 따른다(ClockIcon과 같은 관행).
 */
export function SquarePlusIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <rect
        x="3.8"
        y="3.8"
        width="16.4"
        height="16.4"
        rx="3.2"
        stroke="currentColor"
        strokeWidth="1.6"
      />
      <path
        d="M12 8v8M8 12h8"
        stroke="currentColor"
        strokeWidth="1.6"
        strokeLinecap="round"
      />
    </svg>
  )
}
