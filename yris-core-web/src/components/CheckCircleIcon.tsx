import type { SVGProps } from 'react'

/**
 * Figma `icon-check`(Yris `KlK94NKv8MaH9RHiPjRbYY` · CowatchComingSoon Submitted `97:2738`)에서
 * 내보낸 벡터. 시안 에셋을 그대로 커밋한다 — ClockIcon과 같은 관행.
 *
 * 원 채움 #007004(초록)·체크 white는 시안 고유 2색이라 currentColor로 단색화하지 않는다 —
 * 접수 완료 상태 전용 아이콘이고 시안이 색을 소유한다.
 */
export function CheckCircleIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 20 20"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <circle cx="10" cy="10" r="10" fill="#007004" />
      <path
        d="M5.5 10.05L8.6 13.15L14.5 6.85"
        stroke="white"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
