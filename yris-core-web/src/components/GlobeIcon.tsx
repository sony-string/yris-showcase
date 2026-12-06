import type { SVGProps } from 'react'

/**
 * Figma `icon/globe`(Yris `KlK94NKv8MaH9RHiPjRbYY` · Header `17:2`)에서 내보낸 벡터.
 *
 * Astryx 아이콘 레지스트리에 글로브가 없어 이것만 자체 아이콘으로 둔다(`design-system.md` §4 —
 * "Astryx에 없는 것만"). path 데이터는 내보낸 그대로이고, 시안의 `stroke="#171717"`만
 * `currentColor`로 바꿨다 — raw hex는 다크 모드를 못 따라간다(§2).
 *
 * Astryx `Icon`의 `icon` prop에 컴포넌트로 넘겨 크기·색을 위임한다.
 */
export function GlobeIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 20 20"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M10 17.25C14.0041 17.25 17.25 14.0041 17.25 10C17.25 5.99594 14.0041 2.75 10 2.75C5.99594 2.75 2.75 5.99594 2.75 10C2.75 14.0041 5.99594 17.25 10 17.25Z"
        stroke="currentColor"
        strokeWidth="1.5"
      />
      <path d="M2.75 10H17.25" stroke="currentColor" strokeWidth="1.5" />
      <path
        d="M10 2.75C11.9 4.85 12.9 7.4 12.9 10C12.9 12.6 11.9 15.15 10 17.25C8.1 15.15 7.1 12.6 7.1 10C7.1 7.4 8.1 4.85 10 2.75Z"
        stroke="currentColor"
        strokeWidth="1.5"
      />
    </svg>
  )
}
