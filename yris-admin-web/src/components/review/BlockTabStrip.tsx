import { Badge, StatusDot } from '@astryxdesign/core'
import type { ReviewViewSummary } from '@/schemas/review'
import { blockTabOrder, describeBlockType } from './block-types'
import { REVIEW_MESSAGES } from './messages'
import { statusDotVariant } from './status-display'

interface BlockTabStripProps {
  items: ReviewViewSummary[]
  selectedBlockType: string | null
  onSelect: (blockType: string) => void
}

function tabLabel(blockType: string, item: ReviewViewSummary | undefined) {
  const name = describeBlockType(blockType)
  if (!item) return `${name} — 뷰 없음`
  const base =
    item.signalCount > 0 ? `${name} — 신호 ${item.signalCount}건` : name
  // 다시 만들어질 예정·다시 볼 뷰는 신호 수·승인 차단에 넣지 않는다 — 이름 꼬리와 점 하나로만 알린다.
  const rebuild = item.rebuildPending
    ? `${base} — ${REVIEW_MESSAGES.rebuildPendingTab}`
    : base
  return item.revisitView
    ? `${rebuild} — ${REVIEW_MESSAGES.revisitTab}`
    : rebuild
}

/**
 * 블록 탭 스트립 — 존재·상태 점·신호 수 배지.
 *
 * 아는 10종은 뷰가 없어도 자리를 지키고(없는 블록은 비활성), 계약이 늘린 종류는 슬러그
 * 그대로 뒤에 붙는다. 배지 수는 서버가 행에 실어 준 값이라 화면이 다시 세지 않는다.
 */
export function BlockTabStrip({
  items,
  selectedBlockType,
  onSelect,
}: BlockTabStripProps) {
  const blockTypes = blockTabOrder(items.map((item) => item.blockType))

  return (
    <nav
      aria-label="블록 탭"
      className="border-border bg-surface flex flex-wrap items-center gap-1 rounded-lg border px-3 py-2"
    >
      {blockTypes.map((blockType) => {
        const item = items.find((row) => row.blockType === blockType)
        const isSelected = blockType === selectedBlockType

        return (
          <button
            key={blockType}
            type="button"
            aria-label={tabLabel(blockType, item)}
            aria-current={isSelected ? 'true' : undefined}
            disabled={!item}
            onClick={() => onSelect(blockType)}
            className={`flex items-center gap-2 rounded-full px-3 py-1.5 text-[13px] disabled:opacity-40 ${
              isSelected ? 'bg-muted text-primary font-bold' : 'text-secondary'
            }`}
          >
            <StatusDot
              variant={item ? statusDotVariant(item.status) : 'neutral'}
              label=""
            />
            {describeBlockType(blockType)}
            {item?.rebuildPending && (
              <StatusDot variant="accent" label="" aria-hidden="true" />
            )}
            {item?.revisitView && (
              <StatusDot variant="warning" label="" aria-hidden="true" />
            )}
            {item && item.signalCount > 0 && (
              <Badge variant="error" label={String(item.signalCount)} />
            )}
          </button>
        )
      })}
    </nav>
  )
}
