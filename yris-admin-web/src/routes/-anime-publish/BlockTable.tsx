import { Badge } from '@astryxdesign/core'
import { blockLabel } from '@/lib/block-labels'
import type { BlockType, PublishRow } from '@/schemas/publish'
import { PUBLISH_MESSAGES, formatCurrentPublished } from './messages'

interface BlockTableProps {
  rows: PublishRow[]
  onCompare: (blockType: BlockType) => void
}

/**
 * 경계 블록 표 (FR-1·2).
 *
 * **`rows` 순서 그대로 그린다** — 화면이 다시 정렬하지 않는다(§2 표 1항). 상태도 계약값
 * (`approved`·`published`)을 그대로 적는다: 검수 상태 머신의 어휘라 한글로 옮기면 블록 뷰
 * 탭과 어긋난다(§2 표 5-1항).
 */
export function BlockTable({ rows, onCompare }: BlockTableProps) {
  if (rows.length === 0) {
    return (
      // 같은 문장이 아래 실행 줄에도 선다 — SPEC이 두 자리에 같은 문안을 못 박았다(§2 표 6항 ·
      // 블록 7항). 보조 줄만 시안(146.1B)의 문면을 따라 «어디서 승인하는가»를 덧붙인다.
      <div role="status" className="flex flex-col gap-1 py-14 text-center">
        <p className="text-primary text-[13px] font-bold">
          {PUBLISH_MESSAGES.tableEmptyBeforeApproval}
        </p>
        <p className="text-secondary text-[12px]">
          {PUBLISH_MESSAGES.tableEmptyHint}
        </p>
      </div>
    )
  }

  return (
    <table aria-label="경계 블록 목록" className="w-full border-collapse">
      <thead>
        <tr className="border-border border-b">
          <th
            scope="col"
            className="text-secondary py-2 text-left text-[11.5px] font-medium"
          >
            {PUBLISH_MESSAGES.tableBlockColumn}
          </th>
          <th
            scope="col"
            className="text-secondary py-2 text-left text-[11.5px] font-medium"
          >
            {PUBLISH_MESSAGES.tableStatusColumn}
          </th>
          <th
            scope="col"
            className="text-secondary py-2 text-left text-[11.5px] font-medium"
          >
            {PUBLISH_MESSAGES.tableCurrentColumn}
          </th>
          <th scope="col" className="sr-only">
            판 대조
          </th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <tr key={row.blockType} className="border-border border-b">
            <td className="py-2.5 pr-4">
              <p className="text-primary text-[13px] font-bold">
                {blockLabel(row.blockType)}
              </p>
              {/* 계약값도 함께 둔다 — 어드민이 뷰 키를 눈으로 맞춰야 할 때가 있다(시안). */}
              <p className="text-secondary text-[11px]">{row.blockType}</p>
            </td>
            <td className="w-[180px] py-2.5 pr-4">
              <div className="flex items-center gap-1.5">
                <Badge
                  variant={row.status === 'published' ? 'green' : 'neutral'}
                  label={row.status}
                />
                {/* 신호가 0이면 pill 자체를 그리지 않는다 — 「0 신호」는 뜻이 없다(§2 표 3항). */}
                {row.signalCount > 0 && (
                  <Badge variant="orange" label={`${row.signalCount} 신호`} />
                )}
              </div>
            </td>
            <td className="text-secondary w-[140px] py-2.5 pr-4 text-[12.5px]">
              {formatCurrentPublished(row.currentPublished)}
            </td>
            <td className="w-[60px] py-2.5 text-right">
              <button
                type="button"
                className="text-primary text-[12.5px] underline"
                // 행마다 같은 「비교」가 서므로 이름에 블록을 실어 고유하게 만든다.
                aria-label={`${blockLabel(row.blockType)} 비교`}
                onClick={() => onCompare(row.blockType)}
              >
                {PUBLISH_MESSAGES.tableCompareAction}
              </button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
