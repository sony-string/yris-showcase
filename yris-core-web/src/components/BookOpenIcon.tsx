import type { SVGProps } from 'react'

/**
 * Figma `icon/book-open`(Yris `KlK94NKv8MaH9RHiPjRbYY` · MagazineCard `44:36`)에서 내보낸 벡터.
 *
 * Astryx 아이콘 레지스트리에 book-open이 없어 자체 아이콘으로 둔다(`design-system.md` §4 —
 * "Astryx에 없는 것만"). path 데이터는 내보낸 그대로이고, 시안의 `stroke="#6B6B6B"`만
 * `currentColor`로 바꿨다 — raw hex는 다크 모드를 못 따라간다(§2).
 *
 * Astryx `Icon`의 `icon` prop에 컴포넌트로 넘겨 크기·색을 위임한다.
 */
export function BookOpenIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 15 15"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M2.5 12.1875C2.5 11.7731 2.66462 11.3757 2.95765 11.0826C3.25067 10.7896 3.6481 10.625 4.0625 10.625H12.5M2.5 12.1875C2.5 12.6019 2.66462 12.9993 2.95765 13.2924C3.25067 13.5854 3.6481 13.75 4.0625 13.75H12.5V1.25H4.0625C3.6481 1.25 3.25067 1.41462 2.95765 1.70765C2.66462 2.00067 2.5 2.3981 2.5 2.8125V12.1875Z"
        stroke="currentColor"
        strokeWidth="1.25"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
