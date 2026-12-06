import { useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { netflixCandidatesQueryOptions } from '@/api/cowatch-titles'
import type {
  CowatchTitle,
  FoundBy,
  NetflixPreview,
} from '@/schemas/cowatch-titles'
import type { CollectedTitle } from '@/schemas/netflix-extension'
import { AttachedTitles, NetflixTitleLink } from './AttachedTitles'
import { isMovie, seasonCounts, titleName } from './display'
import { COWATCH_MESSAGES, describeFailure } from './messages'
import { BUTTON, Banner, Pill } from './ui'
import type { NetflixExtension } from './use-netflix-extension'
import type { NetflixPreviewState } from './use-netflix-preview'
import type { TitleWrites } from './use-title-writes'

interface NetflixSourceProps {
  title: CowatchTitle
  preview: NetflixPreviewState
  writes: TitleWrites
  extension: NetflixExtension
  /** 붙은 작품 줄 아래에 둘 요약 줄(다시 수집·끼우기 결과). */
  notice?: ReactNode
}

/** 확장 진행 — 「넷플릭스에서 모으는 중 · 회차 {found}개」(받기 전에는 0). */
function collectingText(found: number | null) {
  return `넷플릭스에서 모으는 중 · 회차 ${found ?? 0}개`
}

/** 주소칸 자리 글(시안 2A · 2B). */
const PLACEHOLDER_FIRST = '넷플릭스 작품 주소 또는 ID'
const PLACEHOLDER_MORE =
  '시즌이 따로 올라온 넷플릭스 작품을 더 붙이려면 주소를 넣는다'

/** 짝을 못 찾았을 때 배너 본문(시안 2C banner/warn). */
const MANUAL_GUIDE =
  '넷플릭스에서 작품 페이지를 열어 주소를 붙여 넣는다. 붙여 넣은 뒤 흐름은 자동으로 찾은 작품과 같다'

/** 「넷플릭스에서 찾기 ↗」 — 작품 이름으로 넷플릭스 검색을 새 탭에 연다. */
function netflixSearchUrl(query: string) {
  return `https://www.netflix.com/search?q=${encodeURIComponent(query)}`
}

/**
 * ② 넷플릭스 작품 찾기 — 붙은 작품 줄(2B) 또는 Wikidata 짝 줄(2A)·짝 없음 배너(2C), 주소칸(늘),
 * 미리 모은 결과 카드(2A·2C).
 *
 * 짝이 하나면 확장이 준비됐을 때 한 번 미리 모은다. 여럿이면 어드민이 하나씩 불러온다(SD-17).
 * 미리 모으기는 저장하지 않고, 「빈 회차에 끼우기」가 그때 모은 결과를 그대로 올린다(LD-3).
 * Wikidata 짝 조회와 떼기는 확장 없이 돈다.
 */
export function NetflixSource({
  title,
  preview,
  writes,
  extension,
  notice,
}: NetflixSourceProps) {
  const hasAttached = title.netflixTitles.length > 0
  const [address, setAddress] = useState('')
  const candidates = useQuery({
    ...netflixCandidatesQueryOptions(title.cowatchTitleId),
    enabled: !hasAttached,
  })
  const pairs = candidates.data?.netflixTitleIds ?? []
  const { mutation, autoPreviewOnce } = preview
  const onlyPair = pairs.length === 1 ? pairs[0] : null
  const isReady = extension.isReady

  function runPreview(input: string, foundBy: FoundBy) {
    mutation.mutate({ input, foundBy })
  }

  // 확인이 끝나기 전에는 미룬다 — 「다시 확인」으로 준비되면 그때 한 번(아직 안 했으면).
  useEffect(() => {
    if (hasAttached || onlyPair === null || !isReady) return
    autoPreviewOnce(onlyPair)
  }, [hasAttached, onlyPair, isReady, autoPreviewOnce])

  function handleAddress(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const input = address.trim()
    if (input === '') return
    runPreview(input, 'MANUAL')
  }

  // 짝을 못 줬다 — 사유 배너와 진한 「주소로 불러오기」(시안 2C). 붙은 작품이 있으면 묻지 않는다.
  const missReason = hasAttached
    ? null
    : candidates.isError || candidates.data?.wikidataStatus === 'FAILED'
      ? COWATCH_MESSAGES.wikidataFailed
      : candidates.data !== undefined && pairs.length === 0
        ? COWATCH_MESSAGES.wikidataEmpty
        : null
  const isLoadingPairs =
    !hasAttached && candidates.data === undefined && !candidates.isError

  return (
    <>
      {missReason !== null && (
        <Banner tone="warn" title={missReason}>
          {`${MANUAL_GUIDE} · `}
          <a
            href={netflixSearchUrl(titleName(title))}
            target="_blank"
            rel="noopener noreferrer"
            className="font-bold underline"
          >
            넷플릭스에서 찾기 ↗
          </a>
        </Banner>
      )}

      {hasAttached ? (
        <div className="flex flex-wrap items-start gap-2">
          <AttachedTitles title={title} writes={writes} />
          <div className="ml-auto flex items-center gap-2">
            {writes.refreshNetflix.isPending && (
              <span className="text-secondary/70 text-[10px]">
                {collectingText(extension.progress.refresh)}
              </span>
            )}
            <button
              type="button"
              aria-label="넷플릭스 다시 수집"
              className={BUTTON.small}
              disabled={writes.isWriting || !isReady}
              onClick={() => writes.refreshNetflix.mutate(undefined)}
            >
              넷플릭스 다시 수집
            </button>
          </div>
        </div>
      ) : isLoadingPairs ? (
        <p className="text-secondary/70 text-[11px]">
          {COWATCH_MESSAGES.loading}
        </p>
      ) : (
        pairs.length > 0 &&
        missReason === null && (
          <ul aria-label="Wikidata 짝" className="flex flex-col gap-2">
            {pairs.map((netflixTitleId) => (
              <li
                key={netflixTitleId}
                className="flex flex-wrap items-center gap-1.5"
              >
                <Pill tone="green">
                  {`넷플릭스 ${netflixTitleId} · Wikidata에서 찾음`}
                </Pill>
                <NetflixTitleLink netflixTitleId={netflixTitleId} />
                <button
                  type="button"
                  aria-label={`넷플릭스 ${netflixTitleId} 불러오기`}
                  className={BUTTON.small}
                  disabled={mutation.isPending || !isReady}
                  onClick={() => runPreview(String(netflixTitleId), 'WIKIDATA')}
                >
                  링크 불러오기
                </button>
              </li>
            ))}
          </ul>
        )
      )}

      {notice}

      <form onSubmit={handleAddress} className="flex items-center gap-2">
        <input
          type="text"
          aria-label="넷플릭스 주소나 ID"
          placeholder={hasAttached ? PLACEHOLDER_MORE : PLACEHOLDER_FIRST}
          value={address}
          onChange={(event) => setAddress(event.target.value)}
          className={`border-border bg-surface text-primary placeholder:text-secondary/70 min-w-0 rounded-[10px] border px-[14px] py-[11px] text-[12px] ${missReason === null ? 'flex-1' : 'w-[620px] max-w-full'}`}
        />
        <button
          type="submit"
          aria-label="주소로 불러오기"
          className={missReason === null ? BUTTON.outlineMd : BUTTON.dark}
          disabled={mutation.isPending || !isReady}
        >
          주소로 불러오기
        </button>
      </form>

      {mutation.isPending && (
        <p role="status" className="text-secondary/70 text-[11px]">
          {collectingText(extension.progress.preview)}
        </p>
      )}
      {mutation.isError && (
        <Banner
          tone="error"
          role="alert"
          title={describeFailure(mutation.error)}
        />
      )}
      {mutation.data && mutation.variables && (
        <PreviewCard
          result={mutation.data.preview}
          collected={mutation.data.collected}
          foundBy={mutation.variables.foundBy}
          tmdbName={titleName(title)}
          isMovie={isMovie(title)}
          writes={writes}
          isReady={isReady}
        />
      )}
    </>
  )
}

/** 미리 모은 결과 카드(시안 2A·2C card/넷플릭스 미리보기) — 머리 한 줄에 알약과 「빈 회차에 끼우기」. */
function PreviewCard({
  result,
  collected,
  foundBy,
  tmdbName,
  isMovie: movie,
  writes,
  isReady,
}: {
  result: NetflixPreview
  /** 미리 모을 때 확장이 모은 그대로 — 끼우기가 다시 모으지 않고 올린다(LD-3). */
  collected: CollectedTitle
  foundBy: FoundBy
  tmdbName: string
  /** 영화 작품 — 시즌별 화수 대신 「영화」 칩 하나(SD-32). */
  isMovie: boolean
  writes: TitleWrites
  isReady: boolean
}) {
  const attachError =
    writes.feedback?.kind === 'netflix-attach' &&
    writes.feedback.tone === 'error'
      ? writes.feedback.text
      : null

  return (
    <section
      aria-label="미리 모은 결과"
      className="border-border bg-surface flex flex-col overflow-hidden rounded-[12px] border"
    >
      <div className="flex flex-wrap items-center gap-2 px-4 py-3">
        <p className="text-primary text-[12px] font-bold">
          {result.netflixTitle}
        </p>
        <Pill tone="gray">{String(result.netflixTitleId)}</Pill>
        {movie ? (
          <Pill tone="gray">{COWATCH_MESSAGES.movie}</Pill>
        ) : (
          seasonCounts(result.episodes).map((season) => (
            <Pill key={season.seasonName} tone="gray">
              {`${season.seasonName} ${season.count}화`}
            </Pill>
          ))
        )}
        <Pill tone="green">
          {`넷플릭스 ${result.episodes.length}화 → 빈 회차 ${result.emptyEpisodeCount}개`}
        </Pill>
        {result.titleMismatch ? (
          <Pill tone="red">≠ 제목 다름 — 같은 작품인지 본다</Pill>
        ) : (
          <Pill tone="green">{`TMDB 「${tmdbName}」 = 제목 같음`}</Pill>
        )}
        <div className="ml-auto flex items-center gap-2">
          <button
            type="button"
            aria-label="빈 회차에 끼우기"
            className={BUTTON.dark}
            disabled={writes.isWriting || !isReady}
            onClick={() => writes.attachNetflix.mutate({ collected, foundBy })}
          >
            빈 회차에 끼우기
          </button>
        </div>
      </div>
      <div className="text-secondary flex flex-col gap-1 px-4 pt-[10px] pb-3 text-[11px]">
        {foundBy === 'MANUAL' && <p>찾은 방법은 「직접 입력」으로 남는다</p>}
        <p>
          {`러닝타임으로 화수를 추정하지 않는다. 찾은 ${result.episodes.length}화를 빈 회차 ${result.emptyEpisodeCount}개와만 대조한다`}
        </p>
        {result.leftoverCount > 0 && (
          <p className="text-orange-vivid">
            {`넷플릭스 회차 ${result.leftoverCount}개가 남는다. TMDB 작품이 맞는지 본다`}
          </p>
        )}
        {result.inUseSkipped > 0 && (
          <p>
            {`다른 같이보기 작품이 쓰는 회차 ${result.inUseSkipped}개는 건너뛴다`}
          </p>
        )}
        {attachError !== null && (
          <p role="alert" className="text-red-vivid">
            {attachError}
          </p>
        )}
      </div>
    </section>
  )
}
