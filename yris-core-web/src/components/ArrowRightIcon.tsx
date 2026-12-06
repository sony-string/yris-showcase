import type { SVGProps } from 'react'

/**
 * Figma `icon/arrow-right`(Yris `KlK94NKv8MaH9RHiPjRbYY` · MagazineCard `44:36`)에서 내보낸 벡터.
 *
 * Astryx 레지스트리에는 `chevronRight`만 있고 화살표는 없다 — 셰브론으로 대체하면 시안의
 * '진행' 어포던스가 '펼침' 어포던스로 읽혀 의미가 바뀐다(`design-system.md` §4).
 * 시안의 `stroke="#171717"`만 `currentColor`로 바꿨다 — raw hex는 다크 모드를 못 따라간다(§2).
 */
export function ArrowRightIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg
      viewBox="0 0 16 16"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      {...props}
    >
      <path
        d="M3.33333 8H12.6667M8.66667 12L12.6667 8L8.66667 4"
        stroke="currentColor"
        strokeWidth="1.33333"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
