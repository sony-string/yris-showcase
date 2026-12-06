import { OUTLINE_BUTTON } from './controls'
import { ENRICHMENT_MESSAGES, formatCountLine } from './messages'

interface CandidatePaginationProps {
  page: number
  /** **응답이 돌려준 쪽 크기**(서버가 접은 실효값) — 화면이 상수로 들지 않는다(SPEC §3). */
  size: number
  /** 좁힌 뒤의 전체 건수. 마지막 쪽 계산의 모수다. */
  totalCount: number
  /** 지금 쪽에 실제로 실린 행 수 — 건수 줄의 범위를 만든다. */
  rowCount: number
  onPageChange: (page: number) => void
}

/** 한 번에 그리는 쪽 번호 수 — 100화 급 작품에서 쪽 버튼이 줄을 넘기지 않게 자른다. */
const PAGE_WINDOW = 9

/** 현재 쪽을 가운데 두고 창을 민다 — 양 끝에서는 창이 목록 안쪽으로 밀린다. */
function pageWindow(page: number, lastPage: number) {
  const start = Math.min(
    Math.max(1, page - Math.floor(PAGE_WINDOW / 2)),
    Math.max(1, lastPage - PAGE_WINDOW + 1),
  )
  const length = Math.min(PAGE_WINDOW, lastPage - start + 1)
  return Array.from({ length }, (_, index) => start + index)
}

/**
 * 쪽 나누기 줄 — 「이전 · 쪽 번호 · 다음」.
 *
 * 형제 탭의 `MetadataPagination`을 쓰지 않는다: 저쪽은 쪽 크기를 화면 상수(`PAGE_SIZE`)로
 * 들고 마지막 쪽을 그 값으로 계산하는데, 이 탭의 쪽 크기는 **서버가 접은 실효값**이라 응답에서
 * 와야 한다. 상수를 쓰면 서버가 기본값을 바꾼 순간 마지막 쪽이 틀어진다.
 */
export function CandidatePagination({
  page,
  size,
  totalCount,
  rowCount,
  onPageChange,
}: CandidatePaginationProps) {
  const lastPage = Math.max(1, Math.ceil(totalCount / size))
  const pages = pageWindow(page, lastPage)

  return (
    <div className="border-border flex items-center justify-between gap-4 border-t px-[22px] py-[13px]">
      <p className="text-secondary text-[12px]">
        {formatCountLine(page, size, rowCount, totalCount)}
      </p>
      <nav
        aria-label={ENRICHMENT_MESSAGES.paginationLabel}
        className="flex shrink-0 gap-[6px]"
      >
        <button
          type="button"
          className={`${OUTLINE_BUTTON} ${page === 1 ? 'text-disabled' : 'text-primary'}`}
          aria-label="이전 페이지"
          disabled={page === 1}
          onClick={() => onPageChange(page - 1)}
        >
          이전
        </button>
        {pages.map((candidate) => (
          <button
            key={candidate}
            type="button"
            className={`${OUTLINE_BUTTON} ${candidate === page ? 'text-primary font-bold' : 'text-secondary'}`}
            aria-label={`${candidate}페이지`}
            aria-current={candidate === page ? 'page' : undefined}
            onClick={() => onPageChange(candidate)}
          >
            {candidate}
          </button>
        ))}
        <button
          type="button"
          className={`${OUTLINE_BUTTON} ${page >= lastPage ? 'text-disabled' : 'text-primary'}`}
          aria-label="다음 페이지"
          disabled={page >= lastPage}
          onClick={() => onPageChange(page + 1)}
        >
          다음
        </button>
      </nav>
    </div>
  )
}
