import { useRef, useState } from 'react'
import type { FormEvent, RefObject } from 'react'
import { Link, createFileRoute } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { z } from 'zod'
import {
  cowatchTitleQueryOptions,
  createCowatchTitle,
  tmdbCandidatesQueryOptions,
  tmdbPreviewQueryOptions,
} from '@/api/cowatch-titles'
import { ApiError } from '@/lib/fetch-client'
import { TITLE_KINDS } from '@/schemas/cowatch-titles'
import type {
  TitleKind,
  TmdbCandidate,
  TmdbCandidates,
} from '@/schemas/cowatch-titles'
import { CandidateList } from './-cowatch-titles/CandidateList'
import { PreviewTable, previewNote } from './-cowatch-titles/PreviewTable'
import { TitleStepper } from './-cowatch-titles/TitleStepper'
import { COWATCH_MESSAGES, describeFailure } from './-cowatch-titles/messages'
import {
  BUTTON,
  Banner,
  CountChip,
  PageHeading,
  Pill,
  StepActions,
  StepCard,
} from './-cowatch-titles/ui'

const newSearchSchema = z.object({
  query: z.string().trim().min(1).max(100).optional().catch(undefined),
  /** 고른 후보의 종류(SD-32). 없거나 틀리면 TV로 본다 — 옛 주소(`tmdbId`만)도 그대로 선다. */
  kind: z.enum(TITLE_KINDS).optional().catch(undefined),
  tmdbId: z.coerce.number().int().positive().optional().catch(undefined),
})

export const Route = createFileRoute('/cowatch/titles/new')({
  validateSearch: newSearchSchema,
  component: CowatchTitleNewPage,
})

/** 카드 머리 — 시안 1A(검색)·1B/1C(저장 전)의 제목·설명 원문. */
const STEP_TITLE = '① TMDB 회차'
const SEARCH_DESCRIPTION =
  '작품 이름(한국어·원제) 또는 TMDB 주소·ID로 검색한다. 고르면 방영된 회차 전부(시즌·화수·제목·방영일·러닝타임)를 받아 뼈대로 저장한다. 넷플릭스 짝은 참고로만 보인다'
const PREVIEW_DESCRIPTION =
  '작품을 고르면 방영된 회차 전부(시즌·화수·제목·방영일·러닝타임)를 받는다. 특별편과 방영 전 회차는 뺀다. 이 목록이 뼈대가 된다. 저장 러닝타임 = (TMDB 분 + 2) × 60초'

/**
 * 작품 추가 — ① 검색(시안 1A)·저장 전 회차 표(시안 1B·1C)(SPEC-FDH-230-web §2 작품 추가).
 *
 * 머리는 작품 화면과 같은 「같이보기 회차 수집」이고 빵부스러기 끝이 「새 작품 연동」(고르면 그 작품
 * 이름), 오른쪽 칩이 「① 검색」·「① 저장 전」이다. 포스터 칸은 없다(작품이 아직 없다).
 *
 * 검색은 **누를 때만** 나간다(입력 중에는 부르지 않는다). 검색어와 고른 작품(종류·TMDB 번호)은 주소에
 * 싣는다 — 새로고침해도 같은 후보·같은 표가 다시 선다. 주소에 `tmdbId`가 있으면 저장 전 표 모양이다.
 * 후보는 TV·영화를 섞어 오고(SD-33), 같은 TMDB 번호도 종류가 다르면 다른 작품이다.
 *
 * 저장하면 작품 화면 ②로 옮기며 기본 포스터 표시(`cowatchAutoPoster`)를 넘긴다 — 작품 화면이 TMDB
 * 배경 첫 장으로 두 칸 포스터를 한 번 만든다(SD-34).
 */
function CowatchTitleNewPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const queryClient = useQueryClient()
  const [draft, setDraft] = useState(search.query ?? '')
  const inputRef = useRef<HTMLInputElement>(null)

  const kind: TitleKind = search.kind ?? 'TV'

  const candidates = useQuery(tmdbCandidatesQueryOptions(search.query ?? ''))
  const preview = useQuery(tmdbPreviewQueryOptions(search.tmdbId, kind))

  const create = useMutation({
    mutationKey: ['cowatch-title-create'],
    mutationFn: (picked: { tmdbId: number; kind: TitleKind }) =>
      createCowatchTitle(picked.tmdbId, picked.kind),
    onSuccess: async ({ result }) => {
      // 응답이 작품 조회 한 벌이다 — 캐시에 앉혀 작품 화면 로더가 다시 묻지 않게 한다.
      queryClient.setQueryData(
        cowatchTitleQueryOptions(result.cowatchTitleId).queryKey,
        result,
      )
      void queryClient.invalidateQueries({ queryKey: ['cowatch-titles'] })
      void queryClient.invalidateQueries({ queryKey: ['cowatch-history'] })
      await navigate({
        to: '/cowatch/titles/$cowatchTitleId',
        params: { cowatchTitleId: String(result.cowatchTitleId) },
        search: { step: 2 },
        replace: true,
        state: { cowatchAutoPoster: true },
      })
    },
    // 실패도 이력에 남는다(TMDB 실패 줄) — 이력만 다시 받는다.
    onError: () =>
      void queryClient.invalidateQueries({ queryKey: ['cowatch-history'] }),
  })

  function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const query = draft.trim()
    if (query === '') return
    if (query === search.query) {
      void candidates.refetch()
      return
    }
    create.reset()
    void navigate({ search: { query } })
  }

  function handleSelect(picked: { tmdbId: number; kind: TitleKind }) {
    create.reset()
    void navigate({
      search: (previous) => ({
        ...previous,
        kind: picked.kind,
        tmdbId: picked.tmdbId,
      }),
    })
  }

  /** 「다른 작품 고르기」·「이전」 — 검색 결과(시안 1A)로 되돌린다. */
  function backToSearch() {
    create.reset()
    void navigate({ search: { query: search.query } })
  }

  const picked =
    search.tmdbId === undefined
      ? undefined
      : candidates.data?.items.find(
          (item) =>
            item.tmdbId === search.tmdbId &&
            (item.kind === 'MOVIE') === (kind === 'MOVIE'),
        )
  const isPreview = search.tmdbId !== undefined
  const existingId = existingIdOf(create.error)

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-col gap-2">
        <nav
          aria-label="빵부스러기"
          className="text-secondary/70 text-[11px] font-medium"
        >
          <Link
            to="/cowatch/titles"
            search={{ page: 1 }}
            className="hover:underline"
          >
            같이보기 작품
          </Link>
          <span aria-hidden>{'  ›  '}</span>
          <span>
            {search.tmdbId === undefined
              ? '새 작품 연동'
              : (picked?.title ?? `TMDB ${search.tmdbId}`)}
          </span>
        </nav>
        <PageHeading
          title={COWATCH_MESSAGES.titlePageTitle}
          description={COWATCH_MESSAGES.titlePageDescription}
          aside={<CountChip>{isPreview ? '① 저장 전' : '① 검색'}</CountChip>}
        />
      </header>

      <TitleStepper current={1} states={null} />

      {search.tmdbId === undefined ? (
        <>
          <StepCard title={STEP_TITLE} description={SEARCH_DESCRIPTION}>
            <form
              onSubmit={handleSearch}
              className="mt-0.5 flex max-w-[720px] items-center gap-2"
            >
              <input
                ref={inputRef}
                type="text"
                aria-label="TMDB 검색"
                placeholder="작품 이름·TMDB 주소·TMDB ID"
                value={draft}
                onChange={(event) => setDraft(event.target.value)}
                className="border-border bg-surface text-primary placeholder:text-secondary/70 min-w-0 flex-1 rounded-[10px] border px-[14px] py-[11px] text-[12px]"
              />
              <button type="submit" className={BUTTON.dark}>
                TMDB 검색
              </button>
            </form>
            <CandidateArea
              hasQuery={search.query !== undefined}
              isLoading={candidates.isFetching && candidates.data === undefined}
              error={candidates.error}
              data={candidates.data}
              onSelect={handleSelect}
              inputRef={inputRef}
            />
          </StepCard>
          <StepActions>
            <Link
              to="/cowatch/titles"
              search={{ page: 1 }}
              className={BUTTON.outline}
            >
              이전
            </Link>
          </StepActions>
        </>
      ) : (
        <>
          <StepCard title={STEP_TITLE} description={PREVIEW_DESCRIPTION}>
            <PickedBar
              tmdbId={search.tmdbId}
              picked={picked}
              onBack={backToSearch}
            />
            {preview.isError ? (
              <Banner
                tone="error"
                role="alert"
                title={describeFailure(preview.error)}
              />
            ) : preview.data === undefined ? (
              <p className="text-secondary text-[12px]">
                {COWATCH_MESSAGES.loading}
              </p>
            ) : (
              <PreviewTable
                key={`${kind}-${search.tmdbId}`}
                preview={preview.data}
                tmdbId={search.tmdbId}
                isMovie={kind === 'MOVIE'}
              />
            )}
            {create.isError && (
              <Banner
                tone="error"
                role="alert"
                title={describeFailure(create.error)}
              >
                {existingId === null ? undefined : (
                  <Link
                    to="/cowatch/titles/$cowatchTitleId"
                    params={{ cowatchTitleId: String(existingId) }}
                    search={{ step: 1 }}
                    className="font-bold underline"
                  >
                    그 작품 화면으로
                  </Link>
                )}
              </Banner>
            )}
          </StepCard>
          <StepActions
            note={
              preview.data === undefined ? undefined : previewNote(preview.data)
            }
          >
            {create.isPending && (
              <span className="text-secondary text-[11px]">
                {COWATCH_MESSAGES.maxWait}
              </span>
            )}
            <button
              type="button"
              className={BUTTON.outline}
              onClick={backToSearch}
            >
              이전
            </button>
            <button
              type="button"
              className={BUTTON.dark}
              aria-busy={create.isPending}
              disabled={preview.data === undefined || create.isPending}
              onClick={() => {
                if (search.tmdbId !== undefined) {
                  create.mutate({ tmdbId: search.tmdbId, kind })
                }
              }}
            >
              저장하고 ②단계로
            </button>
          </StepActions>
        </>
      )}
    </section>
  )
}

/** 409 `cowatch-title-exists`의 확장 필드 — 이미 저장된 그 작품 번호. */
function existingIdOf(error: Error | null): number | null {
  return error instanceof ApiError &&
    error.type === 'cowatch-title-exists' &&
    typeof error.body?.cowatchTitleId === 'number'
    ? error.body.cowatchTitleId
    : null
}

/**
 * 고른 작품 줄(시안 1B picked-bar) — TMDB 번호 알약·이름·「원제 · 연도」·「다른 작품 고르기」.
 * 이름·원제는 후보 목록에서 온다 — 검색어 없이 `tmdbId`만 든 주소로 들어오면 TMDB 번호만 보인다.
 */
function PickedBar({
  tmdbId,
  picked,
  onBack,
}: {
  tmdbId: number
  picked: TmdbCandidate | undefined
  onBack: () => void
}) {
  const year = picked?.firstAirDate?.slice(0, 4)
  return (
    <div className="border-border mt-0.5 flex flex-wrap items-center gap-[10px] rounded-[10px] border py-[10px] pr-[10px] pl-[14px]">
      <Pill tone="coral">{`TMDB ${tmdbId}`}</Pill>
      {picked !== undefined && (
        <>
          <span className="text-primary text-[14px] font-bold">
            {picked.title}
          </span>
          <span className="text-secondary/70 text-[11px]">
            {[picked.originalTitle, year]
              .filter((part) => part !== undefined)
              .join(' · ')}
          </span>
        </>
      )}
      <button
        type="button"
        className={`${BUTTON.outlineMd} ml-auto`}
        onClick={onBack}
      >
        다른 작품 고르기
      </button>
    </div>
  )
}

interface CandidateAreaProps {
  hasQuery: boolean
  isLoading: boolean
  error: Error | null
  data: TmdbCandidates | undefined
  onSelect: (picked: { tmdbId: number; kind: TitleKind }) => void
  inputRef: RefObject<HTMLInputElement | null>
}

function CandidateArea({
  hasQuery,
  isLoading,
  error,
  data,
  onSelect,
  inputRef,
}: CandidateAreaProps) {
  if (!hasQuery) return null
  if (error) {
    return <Banner tone="error" role="alert" title={describeFailure(error)} />
  }
  if (isLoading || data === undefined) {
    return (
      <p className="text-secondary text-[12px]">{COWATCH_MESSAGES.loading}</p>
    )
  }
  return (
    <>
      {data.items.length === 0 ? (
        <p role="status" className="text-primary text-[12px] font-bold">
          {COWATCH_MESSAGES.notInTmdb}
        </p>
      ) : (
        <div className="mt-1">
          <CandidateList
            items={data.items}
            wikidataStatus={data.wikidataStatus}
            onSelect={onSelect}
          />
        </div>
      )}
      <p className="flex flex-wrap items-center gap-1.5 text-[12px]">
        <span className="text-secondary/70">찾는 작품이 없나?</span>
        <button
          type="button"
          className="text-brand-coral font-medium underline"
          onClick={() => {
            inputRef.current?.focus()
            inputRef.current?.select()
          }}
        >
          원제나 TMDB 주소·ID로 다시 찾는다. TMDB에 없는 작품은 등록할 수 없다
        </button>
      </p>
    </>
  )
}
