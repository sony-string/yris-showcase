import type { SVGProps } from 'react'

type LandingIconProps = SVGProps<SVGSVGElement>

/**
 * 랜딩 아이콘 틀 — 24 격자, 1.7px 단선, `currentColor`. 장식이라 보조 기술에서 숨긴다.
 *
 * 새 아이콘은 이 틀 안에 `path`만 그린다(채움·두 색·반짝이 금지 — `temp/landing/STYLE.md`).
 * 크기는 `className`(`size-4` 등)으로, 색은 글씨 색으로 준다.
 */
export function LandingIcon({ children, ...props }: LandingIconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={1.7}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
      focusable={false}
      {...props}
    >
      {children}
    </svg>
  )
}

/** 자물쇠 — 아직 안 본 회차. */
export function LandingLockIcon(props: LandingIconProps) {
  return (
    <LandingIcon {...props}>
      <rect x="5" y="10.5" width="14" height="10" rx="2" />
      <path d="M8.5 10.5V7.5a3.5 3.5 0 0 1 7 0v3" />
    </LandingIcon>
  )
}

/** 재생 — 데모 다시 재생. */
export function LandingPlayIcon(props: LandingIconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M7.5 5.2v13.6a.8.8 0 0 0 1.2.7l11-6.8a.8.8 0 0 0 0-1.4l-11-6.8a.8.8 0 0 0-1.2.7Z" />
    </LandingIcon>
  )
}

/** 일시정지 — 데모 멈춤·플레이어 조작부. */
export function LandingPauseIcon(props: LandingIconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M8.5 5v14M15.5 5v14" />
    </LandingIcon>
  )
}

/** 아래 화살표 — 경계 데모의 「스크롤로 넘기기」 단추와 스크롤 눈금. */
export function LandingArrowDownIcon(props: LandingIconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M12 5v14M6 13l6 6 6-6" />
    </LandingIcon>
  )
}
