import type { ReactNode } from 'react'

/**
 * 접힘 여닫이 한 줄 — 카드 폭을 통째로 쓰는 띠다(Figma `Row/펼치기 · *`).
 *
 * 표 바깥에 두는 이유는 표의 행이 아니기 때문이다 — 목록의 행 수를 세는 자리(쪽 나누기·테스트)가
 * 이 줄을 행으로 세면 안 된다.
 */
interface MetadataDisclosureProps {
  /** 접힘 상태의 이름 — 접근 가능 이름이 된다. 화살표는 이름에 들어가지 않는다. */
  label: string
  isOpen: boolean
  onToggle: () => void
  /** 띠 바탕 — 위아래 줄과 색이 겹치지 않는 쪽을 고른다(시안 실측). */
  tone?: 'muted' | 'plain'
  /** 접힌 채로도 보여야 하는 꼬리표 — 이름 뒤에 붙는다. */
  badge?: ReactNode
}

export function MetadataDisclosure({
  label,
  isOpen,
  onToggle,
  tone = 'muted',
  badge,
}: MetadataDisclosureProps) {
  return (
    <button
      type="button"
      onClick={onToggle}
      className={`border-border flex w-full items-center gap-2 border-t px-[22px] py-[9px] text-left ${tone === 'muted' ? 'bg-muted' : 'bg-surface'}`}
    >
      <span className="text-secondary text-[12px] font-bold">{label}</span>
      {badge}
      <span aria-hidden className="text-secondary text-[10px]">
        {isOpen ? '▴' : '▾'}
      </span>
    </button>
  )
}
