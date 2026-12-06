import { Badge } from '@astryxdesign/core'
import { Link } from '@tanstack/react-router'
import { formatShortTimestamp } from '@/lib/format-timestamp'
import type { InquiryRow } from '@/schemas/inquiries'
import { displayTitleOf, reportSummary, submitterCell } from './display'
import { INQUIRY_STATUS_BADGES } from './status-badge'

/**
 * 문의 목록 표 — 여덟 칸.
 *
 * **행 전체를 누르게 만들지 않는다.** 제목만 링크이고 나머지 칸은 읽는 자리다. 행 클릭은 어드민이
 * 값을 드래그해 복사하려다 상세로 튀는 사고를 만든다 — 여기 칸들(uid·이메일·작품 식별자)은
 * 실제로 복사해 쓰는 값이다.
 */
export function InquiryTable({ rows }: { rows: InquiryRow[] }) {
  return (
    <table aria-label="문의 목록" className="w-full border-collapse">
      <thead>
        <tr className="text-secondary border-border border-b text-left text-[11px]">
          <th scope="col" className="w-[68px] py-2 font-medium">
            ID
          </th>
          <th scope="col" className="w-[120px] py-2 font-medium">
            카테고리
          </th>
          <th scope="col" className="py-2 font-medium">
            제목
          </th>
          <th scope="col" className="w-[220px] py-2 font-medium">
            신고 맥락
          </th>
          <th scope="col" className="w-[180px] py-2 font-medium">
            제출자
          </th>
          <th scope="col" className="w-[110px] py-2 font-medium">
            담당자
          </th>
          <th scope="col" className="w-[100px] py-2 font-medium">
            접수
          </th>
          <th scope="col" className="w-[92px] py-2 font-medium">
            상태
          </th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => {
          const status = INQUIRY_STATUS_BADGES[row.status]
          const title = displayTitleOf(row)
          return (
            <tr key={row.id} className="border-border border-b align-top">
              <td className="text-secondary py-3 text-[12px]">{`#${row.id}`}</td>
              <td className="py-3">
                <Badge variant="neutral" label={row.categoryLabel} />
              </td>
              <td className="py-3 pr-4">
                <Link
                  to="/inquiries/$inquiryId"
                  params={{ inquiryId: String(row.id) }}
                  className="text-primary text-[13px] font-bold"
                  // 표시 제목은 본문 첫 줄이라 길면 잘린다 — 전체 값을 툴팁으로 남긴다.
                  title={title}
                >
                  {title}
                </Link>
              </td>
              <td className="text-secondary py-3 pr-4 text-[12px]">
                {reportSummary(row.report)}
              </td>
              <td className="text-secondary py-3 pr-4 text-[12px]">
                {submitterCell(row.submitter)}
              </td>
              <td className="text-secondary py-3 text-[12px]">
                {row.assigneeAdminId ?? '—'}
              </td>
              <td className="text-secondary py-3 text-[12px]">
                {formatShortTimestamp(row.createdAt)}
              </td>
              <td className="py-3">
                <Badge variant={status.variant} label={status.label} />
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}
