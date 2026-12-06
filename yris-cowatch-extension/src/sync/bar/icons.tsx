import type { SVGProps } from 'react'

/*
 * 싱크 바 아이콘 중 Astryx 기본 아이콘(`clock`·`warning`·`success`·`error`·`info`·`chevronDown`)에
 * 없는 것. Astryx `Icon`의 `icon` 자리에 넘겨 크기·색·`aria-hidden`을 받는다(design-system.md §4).
 * 모양의 정본은 Figma `3544:2`이고, 여기 선은 그 뜻만 옮긴 간이 그림이다.
 */

type IconProps = SVGProps<SVGSVGElement>

function Outline({ children, ...props }: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      {...props}
    >
      {children}
    </svg>
  )
}

export function PauseIcon(props: IconProps) {
  return (
    <Outline {...props}>
      <path d="M9 5v14M15 5v14" />
    </Outline>
  )
}

export function SyncIcon(props: IconProps) {
  return (
    <Outline {...props}>
      <path d="M20 12a8 8 0 0 1-14.3 4.9M4 12a8 8 0 0 1 14.3-4.9" />
      <path d="M18.5 3v4h-4M5.5 21v-4h4" />
    </Outline>
  )
}

export function CrownIcon(props: IconProps) {
  return (
    <Outline {...props}>
      <path d="M4 18h16M4 15l-1-9 5 4 4-6 4 6 5-4-1 9z" />
    </Outline>
  )
}

export function SkipNextIcon(props: IconProps) {
  return (
    <Outline {...props}>
      <path d="M6 5l10 7-10 7zM18 5v14" />
    </Outline>
  )
}

export function MonitorIcon(props: IconProps) {
  return (
    <Outline {...props}>
      <path d="M3 5h18v11H3zM9 20h6" />
    </Outline>
  )
}

export function WifiOffIcon(props: IconProps) {
  return (
    <Outline {...props}>
      <path d="M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 13a10 10 0 0 1 4-2.4M19 13a10 10 0 0 0-2-1.5M2 9.5a15 15 0 0 1 4.5-2.8M22 9.5A15 15 0 0 0 11 5.1M12 20h.01" />
    </Outline>
  )
}
