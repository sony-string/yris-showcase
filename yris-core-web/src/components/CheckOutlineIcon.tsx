import type { SVGProps } from 'react'

/**
 * 윤곽 체크 — 접수 완료 안내가 쓴다.
 *
 * 채운 초록 원(`CheckCircleIcon`)을 쓰지 않는 이유는 이 화면의 톤이다: 고객센터는 흑백 면과
 * 테두리로만 짜여 있어 색 채움 하나가 화면에서 혼자 튄다. 「됐다」를 말하는 데 색까지 필요하지
 * 않고, 알림 신청 배너는 반대로 색 면 위라 그쪽이 채운 아이콘을 쓴다.
 */
export function CheckOutlineIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 40 40"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <circle cx="20" cy="20" r="18" stroke="currentColor" strokeWidth="1.6" />
      <path
        d="M13 20.5L17.8 25L27 15.5"
        stroke="currentColor"
        strokeWidth="1.8"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
