import type { SVGProps } from 'react'
import { LandingIcon } from './LandingIcon'

/**
 * 같이보기 챕터 목업의 작은 아이콘 — 중립 플레이어 조작부·패널을 그린다(넷플릭스 모양 아님).
 *
 * 랜딩 아이콘 틀(`LandingIcon` — 24 격자, 1.7px 단선, `currentColor`) 위에 선만 그린다. 커서만
 * 예외로 채운 화살표다(마우스 포인터 그림이라 아이콘이 아니다).
 */

type IconProps = SVGProps<SVGSVGElement>

export function NextEpisodeIcon(props: IconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M5.5 5.8v12.4a.8.8 0 0 0 1.2.7l9.6-6.2a.8.8 0 0 0 0-1.4L6.7 5.1a.8.8 0 0 0-1.2.7ZM19 5v14" />
    </LandingIcon>
  )
}

export function VolumeIcon(props: IconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M4 9.5h3.5L12 6v12l-4.5-3.5H4v-5ZM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11" />
    </LandingIcon>
  )
}

export function FullscreenIcon(props: IconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5" />
    </LandingIcon>
  )
}

/** 왕관 — 방장. */
export function CrownIcon(props: IconProps) {
  return (
    <LandingIcon {...props}>
      <path d="m3.5 8 4.5 4 4-6.5 4 6.5 4.5-4-1.5 10.5h-14L3.5 8Z" />
    </LandingIcon>
  )
}

/** 방패 — 클린챗이 가린 메시지. */
export function ShieldIcon(props: IconProps) {
  return (
    <LandingIcon {...props}>
      <path d="M12 3 5 6v5.5c0 4.2 2.9 8 7 9.5 4.1-1.5 7-5.3 7-9.5V6l-7-3Z" />
    </LandingIcon>
  )
}
