import { Button } from '@astryxdesign/core/Button'
import type { FieldItem, FieldRow } from './field-rows'

export interface ItemMarker {
  /** 「→ 대기 값: …」 또는 「삭제 대기」. */
  text: string
}

interface FactFieldListProps {
  rows: FieldRow[]
  /** 항목 경로(숫자 마디 포함) → 그 항목에 걸린 대기 명령 표시. */
  markers: ReadonlyMap<string, ItemMarker[]>
  /** 항목 줄의 「지우기」 — null이면 그리지 않는다. 이름에 회차를 넣는다. */
  itemRemoval: {
    episode: number
    isDisabled: boolean
    onRemove: (item: FieldItem) => void
  } | null
}

function cellText(cells: FieldRow[]) {
  return cells
    .filter((cell) => cell.kind === 'field')
    .map((cell) => `${cell.label}: ${cell.value}`)
    .join(' · ')
}

interface ItemListProps {
  row: Extract<FieldRow, { kind: 'items' }>
  markers: FactFieldListProps['markers']
  itemRemoval: FactFieldListProps['itemRemoval']
}

/** 항목 배열 — 항목 하나가 한 줄이다. 항목 안의 배열은 그 줄 아래에 다시 한 줄씩. */
function ItemList({ row, markers, itemRemoval }: ItemListProps) {
  return (
    <ul
      aria-label={`${row.label} ${row.items.length}개`}
      className="flex flex-col gap-1.5"
    >
      {row.items.map((item) => {
        const fieldsText = cellText(item.cells)
        const nested = item.cells.filter((cell) => cell.kind === 'items')
        return (
          <li
            key={item.path}
            data-path={item.path}
            className="border-border flex flex-col gap-1 rounded-[8px] border px-3 py-2"
          >
            <div className="flex flex-wrap items-start justify-between gap-2">
              <p className="text-primary min-w-0 flex-1 text-[12.5px] break-words">
                <span className="font-bold">{item.title}</span>
                {fieldsText && ` · ${fieldsText}`}
              </p>
              {itemRemoval && (
                <Button
                  variant="secondary"
                  size="sm"
                  label="지우기"
                  aria-label={`${itemRemoval.episode}화 ${item.title} 지우기`}
                  isDisabled={itemRemoval.isDisabled}
                  onClick={() => itemRemoval.onRemove(item)}
                />
              )}
            </div>
            {(markers.get(item.path) ?? []).map((marker) => (
              <p
                key={marker.text}
                className="text-brand-coral text-[12px] font-bold"
              >
                {marker.text}
              </p>
            ))}
            {nested.map((cell) => (
              <div key={cell.path} className="flex flex-col gap-1 pl-3">
                <p className="text-secondary text-[12px]">{cell.label}</p>
                <ItemList
                  row={cell}
                  markers={markers}
                  itemRemoval={itemRemoval}
                />
              </div>
            ))}
          </li>
        )
      })}
    </ul>
  )
}

/** 사실의 필드 목록 — 위쪽은 이름표·값 쌍, 항목 배열은 항목마다 한 줄. */
export function FactFieldList({
  rows,
  markers,
  itemRemoval,
}: FactFieldListProps) {
  return (
    <dl className="grid grid-cols-[max-content_1fr] gap-x-3 gap-y-1.5 text-[12.5px]">
      {rows.map((row) => (
        <div key={row.path} className="contents">
          <dt className="text-secondary">{row.label}</dt>
          <dd className="min-w-0">
            {row.kind === 'field' ? (
              <span
                className={
                  row.isMuted ? 'text-secondary opacity-70' : 'text-primary'
                }
              >
                {row.value}
              </span>
            ) : (
              <ItemList row={row} markers={markers} itemRemoval={itemRemoval} />
            )}
          </dd>
        </div>
      ))}
    </dl>
  )
}
