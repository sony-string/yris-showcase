import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useBlocker } from '@tanstack/react-router'
import { animeHeaderQueryOptions } from '@/api/anime'
import { linkSuggestionsQueryOptions } from '@/api/cowatch-titles'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CowatchTitle, LinkSuggestionRow } from '@/schemas/cowatch-titles'
import { LinkRowsTable } from './LinkRowsTable'
import { StepLink } from './StepLink'
import {
  createDraft,
  draftChips,
  duplicateRows,
  isDirty,
  missingLinkedCount,
  suggestedDraft,
  toLinks,
  unusedCowatchNumbers,
} from './link-draft'
import type { LinkDraft } from './link-draft'
import { formatRanges } from './display'
import { COWATCH_MESSAGES, describeFailure, isSlug } from './messages'
import { BUTTON, Banner, Pill, StepActions } from './ui'
import type { TitleWrites } from './use-title-writes'

/** ③ 카드 이름 — 고르기(230.3A) 머리 제목이자 줄 표(230.3B) 카드의 이름이다. */
export const LINK_STEP_TITLE = '③ 우리 작품·회차와 연결'

/** 시안 230.3B 초록 안내의 본문. */
const MATCH_NOTICE =
  '우리 회차가 더 많거나 적으면 남는 쪽은 「매칭 안 됨」으로 남고 직접 지정할 수 있다. 공개 조건은 아니다'

/** 카드 안 진한 중간 버튼(「연결 저장」) — `BUTTON.outlineMd`와 같은 크기. */
const DARK_MD =
  'bg-accent text-on-accent inline-flex items-center justify-center gap-1 rounded-[10px] px-[14px] py-[9px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50'

interface LinkEditorProps {
  animeId: number
  title: CowatchTitle
  writes: TitleWrites
  onChangeAnime: () => void
}

interface DraftState {
  draft: LinkDraft
  initial: LinkDraft
}

/**
 * 고른 우리 작품의 줄 표와 저장(시안 230.3B). 초안은 연결안이 **처음 올 때만** 만들고, 저장이 성공하면
 * 다시 받은 연결안으로 새로 만든다(web §5). 실패로 연결안을 다시 받아도 고치던 초안은 그대로다.
 *
 * 시안에는 저장 버튼이 없지만 저장은 「연결 저장」 한 곳이다 — 「다음 단계」는 이동만 한다(web §3.5).
 */
export function LinkEditor({
  animeId,
  title,
  writes,
  onChangeAnime,
}: LinkEditorProps) {
  const confirm = useConfirm()
  const header = useQuery(animeHeaderQueryOptions(animeId))
  const suggestions = useQuery(
    linkSuggestionsQueryOptions(title.cowatchTitleId, animeId),
  )
  const [state, setState] = useState<DraftState | null>(null)
  /** 저장이 성공했을 때의 연결안 시각 — 그보다 새 연결안이 오면 초안을 다시 만든다. */
  const [rebuildAfter, setRebuildAfter] = useState<number | null>(null)
  const isLinkedAnime = title.anime?.animeId === animeId

  const data = suggestions.data
  if (
    data !== undefined &&
    (state === null ||
      (rebuildAfter !== null && suggestions.dataUpdatedAt > rebuildAfter))
  ) {
    const initial = createDraft(data.rows, isLinkedAnime)
    setState({ draft: initial, initial })
    setRebuildAfter(null)
  }

  const dirty = state !== null && isDirty(state.draft, state.initial)
  const duplicates =
    state === null ? new Set<number>() : duplicateRows(state.draft)

  // 저장하지 않은 변경은 이 화면에만 있다 — 떠나기 전에 묻는다(단계 이동·다른 경로·창 닫기).
  useBlocker({
    shouldBlockFn: ({ current, next }) => {
      if (!dirty) return false
      const nextStep = (next.search as { step?: unknown }).step
      const isLeaving = next.pathname !== current.pathname || nextStep !== 3
      return isLeaving && !window.confirm(COWATCH_MESSAGES.unsavedLinks)
    },
    enableBeforeUnload: dirty,
  })

  const animeName = header.data?.titleKo ?? `우리 작품 #${animeId}`
  const saveError =
    writes.feedback?.kind === 'links-save' && writes.feedback.tone === 'error'
      ? writes.feedback.text
      : null

  function handleSave() {
    if (state === null || duplicates.size > 0) return
    const basis = suggestions.dataUpdatedAt
    writes.saveLinks.mutate(
      { animeId, links: toLinks(state.draft) },
      { onSuccess: () => setRebuildAfter(basis) },
    )
  }

  async function handleUnlink() {
    const confirmed = await confirm({
      title: '이 작품의 우리 작품·회차 연결을 모두 풀까요?',
      description: '같이보기 조회에서 우리 작품·회차 ID만 빠진다',
      destructive: true,
    })
    if (confirmed) writes.saveLinks.mutate({ animeId: null, links: [] })
  }

  return (
    <>
      <section
        aria-label={LINK_STEP_TITLE}
        className="bg-surface flex flex-col gap-3 rounded-[14px] px-7 py-5"
      >
        <div
          role="group"
          aria-label="고른 우리 작품"
          className="border-brand-coral-soft bg-brand-coral-tint/30 flex flex-wrap items-center gap-2 rounded-[10px] border px-4 py-3"
        >
          <p className="text-primary text-[12px] font-bold">{animeName}</p>
          <Pill tone="gray">{`anime_id ${animeId}`}</Pill>
          {data !== undefined && data.rows.length > 0 && (
            <Pill tone="gray">{ourEpisodesLabel(data.rows)}</Pill>
          )}
          <div className="ml-auto flex gap-2">
            <button
              type="button"
              onClick={onChangeAnime}
              className={BUTTON.outlineMd}
            >
              작품 바꾸기
            </button>
            {title.anime !== null && (
              <button
                type="button"
                disabled={writes.isWriting}
                onClick={() => void handleUnlink()}
                className={BUTTON.outlineMd}
              >
                연결 끊기
              </button>
            )}
          </div>
        </div>

        {suggestions.isError && data === undefined ? (
          isSlug(suggestions.error, 'anime-not-found') ? (
            <Banner
              tone="error"
              role="alert"
              title={describeFailure(suggestions.error)}
            />
          ) : (
            <AreaError
              area="연결안"
              message={COWATCH_MESSAGES.loadFailed}
              onRetry={() => void suggestions.refetch()}
            />
          )
        ) : data === undefined || state === null ? (
          <p className="text-secondary text-[11px]">
            {COWATCH_MESSAGES.loading}
          </p>
        ) : (
          <>
            <Notices
              title={title}
              registrationTmdbId={data.anime.registrationTmdbId}
              rowCount={data.rows.length}
              missing={
                isLinkedAnime
                  ? missingLinkedCount(title.episodes, data.rows)
                  : 0
              }
            />
            <Chips
              rows={data.rows}
              draft={state.draft}
              unused={unusedCowatchNumbers(title.episodes, state.draft).length}
            />
            {data.rows.length > 0 && (
              <LinkRowsTable
                rows={data.rows}
                episodes={title.episodes}
                draft={state.draft}
                duplicates={duplicates}
                onChange={(episodeId, value) =>
                  setState({
                    ...state,
                    draft: { ...state.draft, [episodeId]: value },
                  })
                }
                actions={
                  <>
                    <button
                      type="button"
                      onClick={() =>
                        setState({ ...state, draft: suggestedDraft(data.rows) })
                      }
                      className={BUTTON.outlineMd}
                    >
                      처음부터 다시 매칭
                    </button>
                    <SaveButton
                      isPending={writes.saveLinks.isPending}
                      isDisabled={writes.isWriting || duplicates.size > 0}
                      onClick={handleSave}
                    />
                  </>
                }
              />
            )}
            {duplicates.size > 0 && (
              <Banner
                tone="error"
                role="alert"
                title="같은 같이보기 회차가 두 줄에 있다. 한 줄을 고친다"
              />
            )}
            {saveError !== null && (
              <Banner tone="error" role="alert" title={saveError} />
            )}
            {data.rows.length > 0 ? (
              <MatchResult
                rowCount={data.rows.length}
                unmatched={draftChips(data.rows, state.draft).unmatched}
                unused={unusedCowatchNumbers(title.episodes, state.draft)}
              />
            ) : (
              // 우리 회차가 없으면 표가 없어 저장 버튼을 여기 둔다 — 본문은 `{animeId, links: []}`다.
              <div className="flex justify-end">
                <SaveButton
                  isPending={writes.saveLinks.isPending}
                  isDisabled={writes.isWriting}
                  onClick={handleSave}
                />
              </div>
            )}
          </>
        )}
      </section>
      <StepActions>
        <StepLink title={title} step={2} label="이전" />
        <StepLink title={title} step={4} label="다음 단계" isPrimary />
      </StepActions>
    </>
  )
}

/** 「우리 DB 시즌 2개 · 38화」 — 연결안 줄(우리 회차)에서 센다. */
function ourEpisodesLabel(rows: LinkSuggestionRow[]): string {
  const seasons = new Set(rows.map((row) => row.seasonNumber)).size
  return `우리 DB 시즌 ${seasons}개 · ${rows.length}화`
}

function SaveButton({
  isPending,
  isDisabled,
  onClick,
}: {
  isPending: boolean
  isDisabled: boolean
  onClick: () => void
}) {
  return (
    <button
      type="button"
      aria-busy={isPending || undefined}
      disabled={isDisabled}
      onClick={onClick}
      className={DARK_MD}
    >
      연결 저장
    </button>
  )
}

function Notices({
  title,
  registrationTmdbId,
  rowCount,
  missing,
}: {
  title: CowatchTitle
  registrationTmdbId: number | null
  rowCount: number
  missing: number
}) {
  return (
    <>
      {registrationTmdbId !== null && registrationTmdbId !== title.tmdbId && (
        <Banner
          tone="warn"
          role="status"
          title={`작품 등록의 TMDB ${registrationTmdbId}와 다르다. 저장은 된다`}
        />
      )}
      {rowCount === 0 && (
        <Banner
          tone="info"
          role="status"
          title={COWATCH_MESSAGES.noOurEpisodes}
        />
      )}
      {missing > 0 && (
        <Banner
          tone="warn"
          role="status"
          title={`우리 회차가 바뀌어 연결 ${missing}개가 가리키는 회차가 없다. 다시 이어 저장한다`}
        />
      )}
    </>
  )
}

function Chips({
  rows,
  draft,
  unused,
}: {
  rows: LinkSuggestionRow[]
  draft: LinkDraft
  unused: number
}) {
  const chips = draftChips(rows, draft)
  return (
    <div className="flex flex-wrap items-center gap-1.5">
      <Pill tone={chips.auto > 0 ? 'green' : 'gray'}>
        {`자동 매칭 ${chips.auto}`}
      </Pill>
      <Pill tone={chips.manual > 0 ? 'blue' : 'gray'}>
        {`직접 지정 ${chips.manual}`}
      </Pill>
      <Pill tone={chips.unmatched > 0 ? 'orange' : 'gray'}>
        {`매칭 안 됨 ${chips.unmatched}`}
      </Pill>
      <Pill tone={unused > 0 ? 'orange' : 'gray'}>
        {`남는 같이보기 회차 ${unused}`}
      </Pill>
      <p className="text-secondary/70 ml-auto text-[10px]">
        TMDB 통산 화수 기준으로 1화부터 붙였다
      </p>
    </div>
  )
}

/**
 * 표 아래 안내 — 양쪽이 다 붙었으면 초록(시안 230.3B), 아니면 어느 줄도 고르지 않은 같이보기 회차
 * 구간을 제목으로 둔 파란 안내(web §3.5 ③ 「표 아래」).
 */
function MatchResult({
  rowCount,
  unmatched,
  unused,
}: {
  rowCount: number
  unmatched: number
  unused: number[]
}) {
  const isComplete = unmatched === 0 && unused.length === 0
  return (
    <Banner
      tone={isComplete ? 'ok' : 'info'}
      title={
        isComplete
          ? `우리 회차 ${rowCount}화가 모두 같이보기 회차에 붙었다`
          : `어느 줄도 고르지 않은 같이보기 회차 ${formatRanges(unused)}`
      }
    >
      {MATCH_NOTICE}
    </Banner>
  )
}
