import type { SVGProps } from 'react'

/**
 * Figma `icon/clock`(Yris `KlK94NKv8MaH9RHiPjRbYY` · ComingSoonBanner `19:47`)에서 내보낸 벡터.
 *
 * Astryx 레지스트리 의존 대신 시안 에셋을 그대로 커밋한다 — ArrowRightIcon과 같은 관행.
 * 시안의 `stroke="white"`만 `currentColor`로 바꿨다 — 담는 원(bg-accent)의 전경색을 따라간다.
 */
export function ClockIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 28 28"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M14 25.6667C20.4433 25.6667 25.6667 20.4433 25.6667 14C25.6667 7.55668 20.4433 2.33333 14 2.33333C7.55668 2.33333 2.33333 7.55668 2.33333 14C2.33333 20.4433 7.55668 25.6667 14 25.6667Z"
        stroke="currentColor"
        strokeWidth="2.33333"
      />
      <path
        d="M14 7V14L18.6667 16.3333"
        stroke="currentColor"
        strokeWidth="2.33333"
        strokeLinecap="round"
      />
    </svg>
  )
}
