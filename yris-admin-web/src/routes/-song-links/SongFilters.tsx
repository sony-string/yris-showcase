import { Link } from '@tanstack/react-router'
import { CHIP_OFF, CHIP_ON, SOLID_BUTTON, TEXT_INPUT } from './controls'
import type { SongFilter, SongFilterState } from './filters'
import { SONG_MESSAGES } from './messages'

interface SongFiltersProps {
  animeId: string
  /** 잔량 계수 — 처리 3갈래와 구분 표시(기한 지남). 판정 규칙 한 벌에서 나온 값이다. */
  counts: { issue: number; noLink: number; removed: number; verifyDue: number }
  filter: SongFilterState
  onFilterChange: (next: Partial<SongFilterState>) => void
  onCreate: () => void
}

/** 상태 축 — 필터 여섯이 화면의 좁히기 전부다(ARCH §3). 원본 삭제됨은 처리 필요만에 접힌다. */
const FILTER_CHIPS: { value: SongFilter; label: string }[] = [
  { value: 'all', label: '전체' },
  { value: 'action', label: '처리 필요만' },
  { value: 'issue', label: '등록 실패' },
  { value: 'no-link', label: '링크 없는 곡' },
  { value: 'verify-due', label: '확인 기한 지남' },
  { value: 'manual', label: '사람이 넣은 곡' },
]

/**
 * 잔량 계수와 좁히기 줄 — 두 축(상태·검색)이 **함께** 걸린다.
 *
 * 계수와 필터가 같은 판정 함수를 쓴다 — 칩에 적힌 숫자와 그 칩을 눌렀을 때 나오는 행 수가
 * 어긋나면 어드민은 그것을 데이터 이상으로 읽는다(SPEC §3).
 *
 * 좁히기 값은 주소가 유일한 원천이다 — 이 컴포넌트는 상태를 들지 않고 변경만 위로 올린다.
 */
export function SongFilters({
  animeId,
  counts,
  filter,
  onFilterChange,
  onCreate,
}: SongFiltersProps) {
  const remaining = counts.issue + counts.noLink + counts.removed

  function countOf(value: SongFilter) {
    if (value === 'issue') return counts.issue
    if (value === 'no-link') return counts.noLink
    if (value === 'verify-due') return counts.verifyDue
    return null
  }

  return (
    <div className="flex flex-col gap-3">
      {/* 잔량 3갈래가 「오늘 남은 일」이고 기한 지남은 준수 지표라 구분해 센다(FR-10). */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p role="status" className="text-secondary text-[12.5px]">
          {remaining === 0 ? (
            SONG_MESSAGES.noRemaining
          ) : (
            <>
              처리 대상 — 곡 등록 실패{' '}
              <strong className="text-primary">{counts.issue}</strong> · 링크
              없는 자리{' '}
              <strong className="text-primary">{counts.noLink}</strong> · 원본
              삭제됨 <strong className="text-primary">{counts.removed}</strong>
            </>
          )}
          <span className="ml-3">
            확인 기한 지남{' '}
            <strong className="text-primary">{counts.verifyDue}</strong>
          </span>
        </p>
        <button type="button" className={SOLID_BUTTON} onClick={onCreate}>
          곡 직접 등록
        </button>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div
          className="flex flex-wrap items-center gap-2"
          role="group"
          aria-label="상태 좁히기"
        >
          {FILTER_CHIPS.map((chip) => {
            const count = countOf(chip.value)
            return (
              <button
                key={chip.value}
                type="button"
                aria-pressed={filter.filter === chip.value}
                className={filter.filter === chip.value ? CHIP_ON : CHIP_OFF}
                onClick={() => onFilterChange({ filter: chip.value })}
              >
                {count === null ? chip.label : `${chip.label} ${count}`}
              </button>
            )
          })}
        </div>

        <label className="flex items-center gap-2 text-[12px]">
          <span className="text-secondary">곡명 · 가수 검색</span>
          <input
            type="search"
            className={TEXT_INPUT}
            value={filter.q}
            onChange={(event) => onFilterChange({ q: event.target.value })}
          />
        </label>
      </div>

      {/* 소화 대기의 해소 자리를 상주 안내한다 — 반영 실행은 작품 개요 탭 소유다(SD-11). */}
      <p className="text-secondary text-[12.5px]">
        {SONG_MESSAGES.applyNotice}{' '}
        <Link
          to="/anime/$animeId/overviews"
          params={{ animeId }}
          className="text-brand-coral font-bold"
        >
          작품 개요 탭으로 이동
        </Link>
      </p>
    </div>
  )
}
