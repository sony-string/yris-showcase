import type { SVGProps } from 'react'

/**
 * 커버 자리표시의 아이콘 둘 — 「커버 준비 중」의 그림 틀과 「불러오지 못함」의 빗금 그은 그림 틀.
 *
 * Astryx 아이콘 레지스트리에 그림 틀 모양이 없어 직접 그렸다(`design-system.md` §4 — 없는 것만
 * 자체 제작). 획을 `currentColor`로 두어 담는 자리의 전경색을 따라간다 — 밝은 슬롯과 가이드 헤더의
 * 어두운 슬롯이 같은 아이콘을 쓴다.
 */

type IconProps = SVGProps<SVGSVGElement>

const STROKE = {
  stroke: 'currentColor',
  strokeWidth: 1.5,
  strokeLinecap: 'round',
  strokeLinejoin: 'round',
} as const

/** 그림 틀 — 커버가 아직 올라오지 않은 자리. */
export function CoverPendingIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M5 4.5h14a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2Z"
        {...STROKE}
      />
      <path
        d="M9.5 9.25a1.25 1.25 0 1 1-2.5 0 1.25 1.25 0 0 1 2.5 0Z"
        {...STROKE}
      />
      <path
        d="m3.5 16.5 4.2-4.2a1.5 1.5 0 0 1 2.1 0l5.7 5.7M14 15.5l1.7-1.7a1.5 1.5 0 0 1 2.1 0l2.7 2.7"
        {...STROKE}
      />
    </svg>
  )
}

/**
 * 빗금 그은 그림 틀 — 주소는 있는데 그림이 오지 않은 자리.
 *
 * 틀을 빗금이 지나는 두 모서리에서 끊어 그렸다. 빗금 밑에 바탕색 획을 깔아 지우는 방식은 바탕색을
 * 알아야 해서 반투명 슬롯(가이드 헤더) 위에서 성립하지 않는다.
 */
export function CoverLoadFailedIcon(props: IconProps) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path d="m3 3 18 18" {...STROKE} />
      <path d="M8.5 4.5H19a2 2 0 0 1 2 2v9" {...STROKE} />
      <path d="M3 8.5v9a2 2 0 0 0 2 2h10.5" {...STROKE} />
      <path
        d="M16.75 9a1.25 1.25 0 1 1-2.5 0 1.25 1.25 0 0 1 2.5 0Z"
        {...STROKE}
      />
      <path d="m3.5 16.5 3.6-3.6" {...STROKE} />
    </svg>
  )
}
