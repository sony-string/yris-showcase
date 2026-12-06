import { InternationalizationProvider, Pagination } from '@astryxdesign/core'
import { COWATCH_PAGE_SIZE } from '@/api/cowatch-titles'

interface CowatchPaginationProps {
  /** 목록 이름 — 페이지 줄의 접근 가능 이름에 붙는다. */
  label: string
  page: number
  totalCount: number
  onChange: (page: number) => void
}

/**
 * 서버가 쪽을 나누는 목록(같이보기 작품·변경 이력)의 쪽 줄. Astryx 기본 문구가 영어라 이 화면에서
 * 쓰는 조작 이름만 한국어로 덮는다(문의 목록 선례).
 */
export function CowatchPagination({
  label,
  page,
  totalCount,
  onChange,
}: CowatchPaginationProps) {
  const messages = {
    ko: {
      '@astryx.pagination.label': `${label} 페이지`,
      '@astryx.pagination.previous': '이전 페이지',
      '@astryx.pagination.next': '다음 페이지',
      '@astryx.pagination.goToPage': '{page, number}페이지',
    },
  }
  const from = (page - 1) * COWATCH_PAGE_SIZE + 1
  const to = Math.min(page * COWATCH_PAGE_SIZE, totalCount)

  return (
    <div className="flex items-center justify-between gap-4">
      <p className="text-secondary text-[13px]">{`${from}–${to} / 전체 ${totalCount}건`}</p>
      <InternationalizationProvider locale="ko" overrides={messages}>
        <Pagination
          page={page}
          onChange={onChange}
          totalItems={totalCount}
          pageSize={COWATCH_PAGE_SIZE}
        />
      </InternationalizationProvider>
    </div>
  )
}
