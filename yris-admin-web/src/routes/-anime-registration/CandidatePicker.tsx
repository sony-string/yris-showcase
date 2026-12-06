import { useState } from 'react'
import { Button } from '@astryxdesign/core'
import { useQuery } from '@tanstack/react-query'
import { externalAnimeCandidatesQueryOptions } from '@/api/anime'
import type {
  AnilistMediaId,
  CandidateBlock,
  ExternalCandidate,
} from '@/schemas/anime'

/**
 * 외부 작품 식별자 후보 비교·선택 (SPEC-FDH-135-candidate-ui).
 *
 * 두 열은 **서로 독립**이다 — 한쪽 공급자가 죽어도 다른 쪽 후보는 그대로 고를 수 있고, 둘 다
 * 죽어도 폼은 막히지 않는다(식별자를 손으로 넣는 경로가 항상 열려 있다 — PRD NFR-1).
 *
 * 두 축을 합치지 않는다 — AniList는 시즌별 목록이고 TMDB는 작품 단위 단일이라, 같은 작품이 두
 * 열에 다 나오는 것이 정상이다(SD-9).
 *
 * ⚠ 폴더 이름의 앞 `-`는 TanStack Router의 <strong>라우트 제외 접두어</strong>다. 없으면 이
 * 파일이 `/anime-registration/CandidatePicker` 라우트로 등록된다 — ARCH §3이 말한 «라우트 인접»
 * 배치를 그대로 두면서 라우트로 잡히지 않게 하는 유일한 수단이다.
 */

interface CandidateSelection {
  anilistMediaIds: AnilistMediaId[]
  tmdbSeriesId: number | null
}

interface CandidatePickerProps {
  value: CandidateSelection
  onChange: (next: CandidateSelection) => void
  disabled?: boolean
}

/** 값이 비어 오는 것이 정상인 필드의 표기(§3.2). `0화`로 그리면 «방영 중»과 구분이 사라진다. */
const ABSENT_EPISODE_COUNT = '방영 중 / 미정'
const ABSENT_VALUE = '—'

/**
 * AniList가 한국어 제목으로 검색되지 않는다 — 실측에서 `원피스`는 0건, `One Piece`·`ワンピース`는
 * 정상이었다(2026-08-17). 호출은 성공하고 후보만 비어 «조회 실패»로도 그릴 수 없으므로, 그 열의
 * 0건에만 이 안내를 붙인다(§3.3).
 */
const ANILIST_EMPTY_HINT = 'AniList는 영문·일본어 제목으로 검색해 보세요.'

/** 한 시즌이 AniList에서 파트로 갈리면 항목이 여럿이다(SD-14) — 같은 시즌 번호를 여러 후보에 붙인다. */
const MULTI_PART_HINT =
  '한 시즌이 파트로 나뉜 작품은 같은 시즌 번호를 여러 후보에 붙이세요.'

const DIRECT_INPUT_HINT =
  '조회에 실패했습니다. 식별자를 직접 입력할 수 있습니다.'

/** 수익화와 무관하게 지금 적용되는 표기 의무다(`constraints.md` C-6). */
const TMDB_ATTRIBUTION =
  'This product uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.'

export function CandidatePicker({
  value,
  onChange,
  disabled = false,
}: CandidatePickerProps) {
  const [searchTerm, setSearchTerm] = useState('')
  const [submittedTerm, setSubmittedTerm] = useState('')

  // 검색은 명시적 실행이다 — 입력 중에는 호출하지 않는다(ARCH §5). 그 규칙은 «검색어를 언제
  // 쿼리로 넘기는가»가 지킨다: 타이핑은 `searchTerm`만 바꾸고 `submittedTerm`은 버튼이 바꾼다.
  const candidates = useQuery(
    externalAnimeCandidatesQueryOptions(submittedTerm),
  )

  function handleSearch() {
    const trimmed = searchTerm.trim()
    if (trimmed === '') return
    setSubmittedTerm(trimmed)
    // 검색어가 그대로면 쿼리 키도 그대로라 `refetch`가 필요하다 — 서버가 캐시하지 않으므로
    // 재검색은 언제나 새 요청이어야 한다(ARCH §6 D-4).
    if (trimmed === submittedTerm) void candidates.refetch()
  }

  function toggleAnilist(candidate: ExternalCandidate) {
    const selected = value.anilistMediaIds.find(
      (entry) => entry.mediaId === candidate.providerId,
    )
    onChange({
      ...value,
      anilistMediaIds: selected
        ? value.anilistMediaIds.filter(
            (entry) => entry.mediaId !== candidate.providerId,
          )
        : // 시즌 번호는 고른 순서대로 매긴 초깃값일 뿐이고 사람이 고쳐 넣는다. 비워 두지 않는
          // 것은 «시즌 없는 선택»이 폼 검증에서만 걸려 사람이 두 번 오가게 되기 때문이다.
          [
            ...value.anilistMediaIds,
            {
              season: value.anilistMediaIds.length + 1,
              mediaId: candidate.providerId,
            },
          ],
    })
  }

  function changeSeason(mediaId: number, season: number) {
    onChange({
      ...value,
      anilistMediaIds: value.anilistMediaIds.map((entry) =>
        entry.mediaId === mediaId ? { ...entry, season } : entry,
      ),
    })
  }

  /** 하나만 유지한다 — 다시 고르면 이전 선택을 대체한다(SD-9). */
  function selectTmdb(candidate: ExternalCandidate) {
    onChange({ ...value, tmdbSeriesId: candidate.providerId })
  }

  return (
    <section className="flex flex-col gap-4" aria-label="외부 식별자 후보 검색">
      <div className="flex items-end gap-2">
        <label className="flex flex-1 flex-col gap-1">
          <span className="text-secondary text-[12px] font-medium">
            작품 검색어
          </span>
          <input
            type="search"
            value={searchTerm}
            disabled={disabled}
            onChange={(event) => setSearchTerm(event.target.value)}
            placeholder="One Piece"
            className="border-border text-primary rounded-sm border px-3 py-2 text-[13px]"
          />
        </label>
        <Button
          type="button"
          variant="secondary"
          label={candidates.isFetching ? '검색 중…' : '후보 검색'}
          // 검색어가 비면 비활성이다(§3.1) — 빈 검색어로 남의 서비스를 두 번 부르지 않는다.
          isDisabled={
            disabled || searchTerm.trim() === '' || candidates.isFetching
          }
          onClick={handleSearch}
        />
      </div>

      {candidates.data && (
        <div className="grid grid-cols-2 gap-4">
          <CandidateColumn
            title="AniList"
            block={candidates.data.anilist}
            emptyHint={ANILIST_EMPTY_HINT}
            hint={MULTI_PART_HINT}
            renderCandidate={(candidate) => (
              <AnilistCandidateRow
                key={candidate.providerId}
                candidate={candidate}
                season={
                  value.anilistMediaIds.find(
                    (entry) => entry.mediaId === candidate.providerId,
                  )?.season ?? null
                }
                disabled={disabled}
                onToggle={() => toggleAnilist(candidate)}
                onSeasonChange={(season) =>
                  changeSeason(candidate.providerId, season)
                }
              />
            )}
          />
          <CandidateColumn
            title="TMDB"
            block={candidates.data.tmdb}
            attribution={TMDB_ATTRIBUTION}
            renderCandidate={(candidate) => (
              <TmdbCandidateRow
                key={candidate.providerId}
                candidate={candidate}
                selected={value.tmdbSeriesId === candidate.providerId}
                disabled={disabled}
                onSelect={() => selectTmdb(candidate)}
              />
            )}
          />
        </div>
      )}
    </section>
  )
}

/**
 * 열 하나 — 상태가 셋이다: 정상 · 실패 · 후보 0건.
 *
 * **0건과 실패를 같은 문면으로 그리지 않는다**(PRD US-2.3). 0건은 «검색어를 바꿔 보라»이고
 * 실패는 «지금은 이 공급자로 못 찾는다»라, 사람이 할 일이 다르다.
 */
function CandidateColumn({
  title,
  block,
  emptyHint,
  hint,
  attribution,
  renderCandidate,
}: {
  title: string
  block: CandidateBlock
  emptyHint?: string
  hint?: string
  attribution?: string
  renderCandidate: (candidate: ExternalCandidate) => React.ReactNode
}) {
  return (
    <div className="border-border flex flex-col gap-2 rounded-sm border p-3">
      <h3 className="text-primary text-[13px] font-bold">{title}</h3>
      {hint !== undefined && (
        <p className="text-secondary text-[11px]">{hint}</p>
      )}

      {block.status === 'failed' ? (
        <p role="status" className="text-error text-[12px]">
          {DIRECT_INPUT_HINT}
        </p>
      ) : block.candidates.length === 0 ? (
        <p role="status" className="text-secondary text-[12px]">
          후보 없음{emptyHint === undefined ? '' : ` — ${emptyHint}`}
        </p>
      ) : (
        <ul className="flex flex-col gap-2">
          {block.candidates.map((candidate) => renderCandidate(candidate))}
        </ul>
      )}

      {attribution !== undefined && (
        <p className="text-secondary mt-2 text-[10px] leading-snug">
          <img
            src="/images/tmdb-logo.svg"
            alt="TMDB"
            className="mb-1 h-3 object-contain"
          />
          {attribution}
        </p>
      )}
    </div>
  )
}

/** 후보 한 줄의 공통 표시 — 실사 구분과 겹침은 **응답 값을 그대로** 쓴다(화면이 다시 판정하지 않는다). */
function CandidateSummary({ candidate }: { candidate: ExternalCandidate }) {
  return (
    <span className="flex flex-col gap-0.5">
      <span className="text-primary text-[13px] font-medium">
        {candidate.title ?? ABSENT_VALUE}
        {candidate.isLiveAction && (
          <span className="bg-error ml-1 rounded-xs px-1 py-0.5 text-[10px] font-bold text-white">
            실사
          </span>
        )}
      </span>
      <span className="text-secondary text-[11px]">
        {candidate.year ?? ABSENT_VALUE} · {candidate.format ?? ABSENT_VALUE} ·{' '}
        {candidate.episodeCount === null
          ? ABSENT_EPISODE_COUNT
          : `${candidate.episodeCount}화`}
      </span>
      {/* 겹쳐도 선택 자체는 막지 않는다 — 최종 차단은 저장 요청의 서버 판정이 한다(ARCH §6 D-3). */}
      {candidate.conflict !== null && (
        <span className="text-error text-[11px]">
          이미 작품 #{candidate.conflict.animeId}이(가) 쓰는 식별자입니다
        </span>
      )}
    </span>
  )
}

function AnilistCandidateRow({
  candidate,
  season,
  disabled,
  onToggle,
  onSeasonChange,
}: {
  candidate: ExternalCandidate
  season: number | null
  disabled: boolean
  onToggle: () => void
  onSeasonChange: (season: number) => void
}) {
  return (
    <li className="flex items-start gap-2">
      <input
        type="checkbox"
        checked={season !== null}
        disabled={disabled}
        onChange={onToggle}
        aria-label={`${candidate.title ?? String(candidate.providerId)} 선택`}
        className="mt-1"
      />
      <CandidateSummary candidate={candidate} />
      {season !== null && (
        <label className="ml-auto flex items-center gap-1">
          <span className="text-secondary text-[11px]">시즌</span>
          <input
            type="number"
            min={1}
            value={season}
            disabled={disabled}
            onChange={(event) => onSeasonChange(Number(event.target.value))}
            aria-label={`${candidate.title ?? String(candidate.providerId)} 시즌 번호`}
            className="border-border w-14 rounded-xs border px-1 py-0.5 text-[12px]"
          />
        </label>
      )}
    </li>
  )
}

function TmdbCandidateRow({
  candidate,
  selected,
  disabled,
  onSelect,
}: {
  candidate: ExternalCandidate
  selected: boolean
  disabled: boolean
  onSelect: () => void
}) {
  return (
    <li className="flex items-start gap-2">
      <input
        type="radio"
        name="tmdb-candidate"
        checked={selected}
        disabled={disabled}
        onChange={onSelect}
        aria-label={`${candidate.title ?? String(candidate.providerId)} 선택`}
        className="mt-1"
      />
      <CandidateSummary candidate={candidate} />
    </li>
  )
}
