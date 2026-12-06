import { OUTLINE_BUTTON } from './controls'
import { PAGE_SIZE } from '@/lib/pagination'

interface MetadataPaginationProps {
  /** 목록 이름 — 두 목록이 한 화면에 있어 조작 이름이 겹치면 안 된다. */
  label: string
  page: number
  onPageChange: (page: number) => void
  /** 모수는 **지금 보이는 행 수**다 — 접힘을 펼치면 이 값이 늘고 쪽이 다시 계산된다. */
  totalItems: number
  /** 좌측 건수 줄. 목록마다 세는 갈래가 달라 문자열로 받는다. */
  countLabel: string
}

/** 한 번에 그리는 쪽 번호 수 — 1,000화 급 작품에서 쪽 버튼이 줄을 넘기지 않게 자른다. */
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
 * 회차 목록·소스 매핑 목록이 함께 쓰는 쪽 나누기 줄(Figma `Footer` · `Pagination`).
 *
 * Astryx `Pagination` 대신 여기서 그리는 이유는 조형이다 — 시안은 화살표 아이콘이 아니라
 * 「이전 · 쪽 번호 · 다음」 세 종류의 **테두리 버튼**이고, 갈 수 없는 쪽은 글자만 흐려진다.
 */
export function MetadataPagination({
  label,
  page,
  onPageChange,
  totalItems,
  countLabel,
}: MetadataPaginationProps) {
  const lastPage = Math.max(1, Math.ceil(totalItems / PAGE_SIZE))
  const pages = pageWindow(page, lastPage)

  return (
    <div className="border-border flex items-center justify-between gap-4 border-t px-[22px] py-[13px]">
      <p className="text-secondary text-[12px]">{countLabel}</p>
      <nav aria-label={label} className="flex shrink-0 gap-[6px]">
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
          className={`${OUTLINE_BUTTON} ${page === lastPage ? 'text-disabled' : 'text-primary'}`}
          aria-label="다음 페이지"
          disabled={page === lastPage}
          onClick={() => onPageChange(page + 1)}
        >
          다음
        </button>
      </nav>
    </div>
  )
}
