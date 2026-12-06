import { Badge } from '@astryxdesign/core'
import type { BadgeVariant } from '@astryxdesign/core'
import { Link } from '@tanstack/react-router'
import type { GuideRequestRow, GuideStatus } from '@/schemas/guide-requests'
import { animeLabel, formatSeoulShort } from './display'

/** 상태 알약 — 아직 할 일이 남은 준비 중은 회색, 끝난 공개는 초록. */
const GUIDE_STATUS_BADGES: Record<
  GuideStatus,
  { label: string; variant: BadgeVariant }
> = {
  preparing: { label: '준비 중', variant: 'neutral' },
  published: { label: '가이드 공개', variant: 'green' },
}

const HEADERS = [
  { label: '순위', className: 'w-[52px]' },
  { label: '작품', className: '' },
  { label: '상태', className: 'w-[112px]' },
  { label: '전체 요청', className: 'w-[104px]' },
  { label: '회원', className: 'w-[88px]' },
  { label: '비회원', className: 'w-[88px]' },
  { label: '최근 요청', className: 'w-[120px]' },
  { label: '바로가기', className: 'w-[180px]' },
]

const SHORTCUT_CLASS =
  'border-border text-primary rounded-[8px] border px-2.5 py-1 text-[11px] whitespace-nowrap'

/**
 * 가이드 요청 표 — 여덟 칸. 순서는 서버가 정한 그대로이고 순위는 그 순서다.
 *
 * 행 전체를 누르게 만들지 않는다. 갈 곳이 둘(작품 관리·가이드 생성)이라 행 하나에 목적지를
 * 하나로 정할 수 없고, 바로가기 칸의 링크가 그 둘을 나눠 갖는다.
 */
export function GuideRequestTable({ rows }: { rows: GuideRequestRow[] }) {
  return (
    <table aria-label="가이드 요청 목록" className="w-full border-collapse">
      <thead>
        <tr className="text-secondary border-border border-b text-left text-[11px]">
          {HEADERS.map((header) => (
            <th
              key={header.label}
              scope="col"
              className={`py-2 font-medium ${header.className}`}
            >
              {header.label}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((row, index) => (
          <GuideRequestTableRow key={row.animeId} row={row} rank={index + 1} />
        ))}
      </tbody>
    </table>
  )
}

function GuideRequestTableRow({
  row,
  rank,
}: {
  row: GuideRequestRow
  rank: number
}) {
  const status = GUIDE_STATUS_BADGES[row.guideStatus]
  const label = animeLabel(row)
  return (
    <tr className="border-border border-b align-middle">
      <td className="text-secondary py-2 text-[12px]">{rank}</td>
      <td className="py-2 pr-4">
        <div className="flex min-w-0 items-center gap-2.5">
          {row.coverAssetUrl ? (
            <img
              src={row.coverAssetUrl}
              alt=""
              className="bg-muted aspect-[2/3] w-8 shrink-0 rounded-[4px] object-cover"
            />
          ) : (
            <span className="bg-muted aspect-[2/3] w-8 shrink-0 rounded-[4px]" />
          )}
          <div className="flex min-w-0 flex-col gap-0.5">
            <span
              className="text-primary truncate text-[13px] font-bold"
              title={label}
            >
              {label}
            </span>
            {/* 제목이 없으면 위 줄이 이미 식별자라 같은 값을 두 번 쓰지 않는다. */}
            {row.titleKo !== null && (
              <span className="text-secondary text-[11px]">{`anime #${row.animeId}`}</span>
            )}
          </div>
        </div>
      </td>
      <td className="py-2">
        <Badge variant={status.variant} label={status.label} />
      </td>
      <td className="text-primary py-2 text-[15px] font-bold">
        {row.totalCount}
      </td>
      <td className="text-primary py-2 text-[13px]">{row.memberCount}</td>
      <td className="text-secondary py-2 text-[13px]">{row.visitorCount}</td>
      <td className="text-secondary py-2 text-[12px]">
        {formatSeoulShort(row.lastRequestedAt)}
      </td>
      <td className="py-2">
        {/* 행마다 같은 글자가 반복되니 읽어 주는 이름에 작품을 붙여 구분한다. */}
        <div className="flex gap-1.5">
          <Link
            to="/anime/manage/$animeId"
            params={{ animeId: String(row.animeId) }}
            aria-label={`${label} 작품 관리`}
            className={SHORTCUT_CLASS}
          >
            작품 관리 <span aria-hidden="true">›</span>
          </Link>
          <Link
            to="/anime/generate"
            search={{ animeId: row.animeId }}
            aria-label={`${label} 가이드 생성`}
            className={SHORTCUT_CLASS}
          >
            가이드 생성 <span aria-hidden="true">›</span>
          </Link>
        </div>
      </td>
    </tr>
  )
}
