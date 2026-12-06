import type { SVGProps } from 'react'

/**
 * 웹 채팅 화면의 아이콘 — 채팅 참여 시안(FDH-344 Main·PcChat·CardStates, 24×24 선)에서 옮겼다. Astryx
 * 레지스트리에 있는 모양(뒤로·더보기·오른쪽 꺾쇠)은 Astryx `Icon`을 쓴다.
 */

type IconProps = SVGProps<SVGSVGElement>

function Line({ children, strokeWidth = 2, ...props }: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
      {...props}
    >
      {children}
    </svg>
  )
}

/** 「<방 OTT>에서 열기」의 대각선 화살표. */
export function OpenArrowIcon(props: IconProps) {
  return (
    <Line strokeWidth={2.2} {...props}>
      <path d="M7 17L17 7M9 7h8v8" />
    </Line>
  )
}

/** 「입장 알림」 — 채팅 속 입장 줄과 같은 들어오는 화살표(입장 알림 시안 3). */
export function JoinIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4" />
      <path d="M10 17l5-5-5-5" />
      <path d="M15 12H3" />
    </Line>
  )
}

/** 「다시 연결」. */
export function RefreshIcon(props: IconProps) {
  return (
    <Line strokeWidth={2.2} {...props}>
      <path d="M20 11a8 8 0 1 0-2.3 5.7" />
      <path d="M20 5v6h-6" />
    </Line>
  )
}

/** ⋯ 방 메뉴의 클린챗 줄. */
export function ShieldIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M12 3 4 6v6c0 5 3.4 8.4 8 9 4.6-.6 8-4 8-9V6l-8-3z" />
    </Line>
  )
}

/** ⋯ 방 메뉴의 다크 모드 줄. */
export function MoonIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M20 14.5A8 8 0 0 1 9.5 4 8 8 0 1 0 20 14.5z" />
    </Line>
  )
}

/** ⋯ 방 메뉴의 「방 링크 복사」 줄 — 확장 `components/chat/link.svg`와 같은 모양. */
export function LinkIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
      <path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
    </Line>
  )
}

/** ⋯ 방 메뉴의 시청자 목록 줄. */
export function ViewersIcon(props: IconProps) {
  return (
    <Line {...props}>
      <circle cx="9" cy="8" r="3.5" />
      <path d="M2.5 20a6.5 6.5 0 0 1 13 0" />
      <path d="M16 4.6a3.5 3.5 0 0 1 0 6.8M18 14.2a6.5 6.5 0 0 1 3.5 5.8" />
    </Line>
  )
}

/** 강퇴 안내의 나가는 문. */
export function ExitIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4" />
      <path d="M9 8l-4 4 4 4M5 12h10" />
    </Line>
  )
}

/** 「PiP로 띄우기」 — 화면 안의 작은 화면(SPEC-FDH-344-popout, 시안 PcChat). */
export function PipIcon(props: IconProps) {
  return (
    <Line {...props}>
      <rect x="3" y="5" width="18" height="14" rx="2" />
      <rect x="12" y="11" width="7" height="6" rx="1" />
    </Line>
  )
}

/** 「새 창으로 띄우기」. */
export function NewWindowIcon(props: IconProps) {
  return (
    <Line {...props}>
      <path d="M14 4h6v6" />
      <path d="M20 4l-8 8" />
      <path d="M19 14v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2h4" />
    </Line>
  )
}

/** 비회원 안내 카드의 사람(로그인하면 내 이름으로). */
export function PersonIcon(props: IconProps) {
  return (
    <Line {...props}>
      <circle cx="12" cy="8" r="4" />
      <path d="M4 20.5c1.4-3.6 4.4-5.5 8-5.5s6.6 1.9 8 5.5" />
    </Line>
  )
}
