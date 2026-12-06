import { CELL_BASE_CLASS, CELL_CLASSES, CELL_LABELS } from './plot-basis'
import type { CellKind } from './plot-basis'

interface PlotBasisCellsProps {
  /** 접근 가능한 이름 — 칸 묶음이 무엇의 회차인지. */
  label: string
  cells: readonly { ordinal: number; kind: CellKind }[]
}

/**
 * 읽기 전용 회차 칸 줄 — 잡 실행 카드가 이번 범위의 원천을 보인다. 모양은 편집 화면의 회차 목록과
 * 같다(ARCH §3) — 두 화면이 같은 회차를 다른 색으로 말하지 않게 한다.
 */
export function PlotBasisCells({ label, cells }: PlotBasisCellsProps) {
  return (
    <ul aria-label={label} className="flex flex-wrap gap-1">
      {cells.map((cell) => (
        <li
          key={cell.ordinal}
          aria-label={`${cell.ordinal}화 ${CELL_LABELS[cell.kind]}`}
          className={`${CELL_BASE_CLASS} ${CELL_CLASSES[cell.kind]}`}
        >
          {cell.ordinal}
        </li>
      ))}
    </ul>
  )
}

/** 범례 — 칸 모양 네 갈래의 뜻. */
export function PlotBasisLegend() {
  return (
    <ul
      aria-label="칸 모양"
      className="text-secondary flex flex-wrap items-center gap-x-3.5 gap-y-1 text-[12px]"
    >
      {(Object.keys(CELL_LABELS) as CellKind[]).map((kind) => (
        <li key={kind} className="flex items-center gap-1.5">
          <span
            aria-hidden="true"
            className={`size-3.5 rounded-[3px] ${CELL_CLASSES[kind]}`}
          />
          {CELL_LABELS[kind]}
        </li>
      ))}
    </ul>
  )
}
