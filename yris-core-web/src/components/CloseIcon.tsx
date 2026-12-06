import type { SVGProps } from 'react'

/**
 * Figma `icon/close`(Yris `KlK94NKv8MaH9RHiPjRbYY` · EpisodeModal close-chip `49:37`)에서
 * 내보낸 벡터. 시안의 stroke 고정색만 `currentColor`로 바꿨다 — 담는 칩(스크림 배경)의
 * 전경색을 따라간다. ClockIcon과 같은 관행.
 */
export function CloseIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 18 18"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M13.5 4.5L4.5 13.5M4.5 4.5L13.5 13.5"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
      />
    </svg>
  )
}
