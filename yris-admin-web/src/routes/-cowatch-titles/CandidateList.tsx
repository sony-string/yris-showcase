import { Link } from '@tanstack/react-router'
import type { TitleKind, TmdbCandidate } from '@/schemas/cowatch-titles'
import { isMovie } from './display'
import { kindLabel } from './messages'
import { BUTTON, Pill } from './ui'

interface CandidateListProps {
  items: TmdbCandidate[]
  wikidataStatus: string
  onSelect: (picked: { tmdbId: number; kind: TitleKind }) => void
}

/** 넷플릭스 짝 알약 — 참고일 뿐이고 실제 붙이기는 ②에서 한다(SD-17). */
function NetflixHint({
  item,
  wikidataStatus,
}: {
  item: TmdbCandidate
  wikidataStatus: string
}) {
  if (item.netflixTitleIds.length > 0) {
    return (
      <Pill tone="green">
        {`넷플릭스 ${item.netflixTitleIds.join(', ')} · Wikidata에서 찾음(참고)`}
      </Pill>
    )
  }
  return (
    <Pill tone="orange">
      {wikidataStatus === 'FAILED'
        ? 'Wikidata 응답 없음 — ②에서 주소 입력'
        : '넷플릭스 못 찾음 — ②에서 주소 입력'}
    </Pill>
  )
}

/**
 * TMDB 후보 목록(시안 1A) — 카드마다 자리표시 포스터·종류 표지(「TV」·「영화」)와 이름·「연도 ·
 * 원제」·TMDB 번호와 넷플릭스 짝 알약, 오른쪽에 「이 작품 선택」. 포스터는 API가 주지 않아 회색 자리만
 * 둔다.
 *
 * TV·영화를 서버 순서 그대로 섞어 그린다(SD-33). 영화의 연도는 개봉 해다(`firstAirDate`가 개봉일).
 * 같은 TMDB 번호도 종류가 다르면 다른 작품이라 행 열쇠에 종류를 넣는다.
 *
 * 이미 저장된 작품은 고를 수 없고 그 작품 ①로 가는 링크를 단다 — 같은 종류·TMDB 번호를 두 번
 * 저장하면 서버가 409로 거절한다.
 */
export function CandidateList({
  items,
  wikidataStatus,
  onSelect,
}: CandidateListProps) {
  return (
    <ul aria-label="TMDB 후보" className="flex flex-col gap-2.5">
      {items.map((item) => {
        const year = item.firstAirDate?.slice(0, 4)
        const isSaved = item.savedCowatchTitleId !== null
        const kind: TitleKind = isMovie(item) ? 'MOVIE' : 'TV'
        return (
          <li
            key={`${item.kind}-${item.tmdbId}`}
            className="border-border flex items-center gap-[14px] rounded-[12px] border px-4 py-[14px]"
          >
            <span
              aria-hidden
              className="bg-muted h-[74px] w-[52px] shrink-0 rounded-[8px]"
            />
            <div className="flex min-w-0 flex-col gap-[5px]">
              <p className="text-primary flex items-center gap-1.5 text-[13px] font-bold">
                <Pill tone={kind === 'MOVIE' ? 'blue' : 'gray'}>
                  {kindLabel(item.kind)}
                </Pill>
                <span>{item.title}</span>
              </p>
              <p className="text-secondary text-[11px]">
                {[year, item.originalTitle]
                  .filter((part) => part !== undefined)
                  .join(' · ')}
              </p>
              <div className="flex flex-wrap gap-1.5">
                <Pill tone="gray">{`TMDB ${item.tmdbId}`}</Pill>
                <NetflixHint item={item} wikidataStatus={wikidataStatus} />
              </div>
            </div>
            <div className="ml-auto flex shrink-0 items-center gap-3">
              {item.savedCowatchTitleId !== null && (
                <Link
                  to="/cowatch/titles/$cowatchTitleId"
                  params={{ cowatchTitleId: String(item.savedCowatchTitleId) }}
                  search={{ step: 1 }}
                  className="text-brand-coral text-[11px] font-bold hover:underline"
                >
                  저장된 작품 화면
                </Link>
              )}
              <button
                type="button"
                aria-label={`${item.title} 선택`}
                className={BUTTON.outlineMd}
                disabled={isSaved}
                onClick={() => onSelect({ tmdbId: item.tmdbId, kind })}
              >
                이 작품 선택
              </button>
            </div>
          </li>
        )
      })}
    </ul>
  )
}
