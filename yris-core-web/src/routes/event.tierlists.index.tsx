import { useEffect, useState } from 'react'
import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { Icon } from '@astryxdesign/core/Icon'
import { Selector } from '@astryxdesign/core/Selector'
import { tierBoardsInfiniteQueryOptions } from '@/api/tier-list'
import { useDocumentHead } from '@/hooks/use-document-head'
import { ensureBootSession } from '@/lib/boot-session'
import { currentLanguage } from '@/lib/i18n'
import { TIER_BOARD_SORTS, type TierBoardSort } from '@/schemas/tier-list'
import { MyTierBoardButton } from './-tier-list/MyTierBoardButton'
import { ensureTierIdentity } from './-tier-list/tier-identity'
import { TierBoardList } from './-tier-list/TierBoardList'

const DEBOUNCE_MS = 300
/** 검색어 길이 상한(R-4) — 앞뒤 공백을 걷고 코드 포인트로 잰다. */
const QUERY_MAX_LENGTH = 40

const SORT_KEYS: Record<TierBoardSort, string> = {
  recommended: 'tierList.list.sort.recommended',
  newest: 'tierList.list.sort.newest',
  oldest: 'tierList.list.sort.oldest',
}

const tierListSearchSchema = z.object({
  q: z.string().max(QUERY_MAX_LENGTH).optional().catch(undefined),
  sort: z.enum(TIER_BOARD_SORTS).optional().catch(undefined),
  mine: z.literal(1).optional().catch(undefined),
})

function normalizeQuery(value: string): string {
  return value.trim().normalize('NFC')
}

/**
 * `/event/tierlists` — 티어표 목록(SPEC-FDH-392-board-web §2 「목록」). 검색어·정렬·내 티어표 토글은 주소가 원천이고
 * 기본값은 주소에 적지 않는다. 내비게이션에는 넣지 않는다(ARCH §3).
 */
export const Route = createFileRoute('/event/tierlists/')({
  validateSearch: tierListSearchSchema,
  // 내 티어표는 로그인 상태로 갈린다 — 세션이 정해지기 전에 받으면 계정의 티어표가 빠진다.
  beforeLoad: async ({ search }) => {
    if (search.mine === 1) await ensureBootSession(search.auth === undefined)
  },
  loaderDeps: ({ search }) => ({
    q: search.q ?? '',
    sort: search.sort ?? 'recommended',
    mine: search.mine === 1,
  }),
  // 첫 진입만 첫 쪽을 기다린다 — 검색·정렬을 바꾸는 동안은 앞 결과를 둔 채 목록이 받는다.
  loader: async ({ context, deps, cause }) => {
    // 만들기와 내 티어표가 방문자 번호를 싣는다 — 내 티어표만 기다리고, 나머지는 준비만 시작한다.
    const identity = ensureTierIdentity(context.queryClient, currentLanguage())
    if (deps.mine) await identity
    const prefetch = context.queryClient
      .prefetchInfiniteQuery(
        tierBoardsInfiniteQueryOptions(deps.sort, deps.q, deps.mine),
      )
      .catch(() => undefined)
    return cause === 'enter' ? prefetch : undefined
  },
  component: TierListsPage,
})

function TierListsPage() {
  const { t } = useTranslation()
  useDocumentHead({
    title: t('meta.tierList.title'),
    description: t('meta.tierList.description'),
    isIndexable: true,
  })
  const { q = '', sort = 'recommended', mine } = Route.useSearch()
  const isMine = mine === 1
  const navigate = useNavigate({ from: Route.fullPath })
  // 입력 버퍼는 이 화면 값, 확정 검색어는 주소다 — 주소가 밖에서 바뀔 때(뒤로 가기 등)만 버퍼를 맞춘다.
  const [buffer, setBuffer] = useState(q)
  const [isComposing, setIsComposing] = useState(false)
  const [prevQ, setPrevQ] = useState(q)
  const normalized = normalizeQuery(buffer)
  if (q !== prevQ) {
    setPrevQ(q)
    if (q !== normalized) setBuffer(q)
  }
  const isTooLong = [...normalized].length > QUERY_MAX_LENGTH

  // 300ms 멈추면 주소에 올린다 — 한글 조합 중·길이 초과는 올리지 않는다.
  useEffect(() => {
    if (isComposing || isTooLong || normalized === q) return
    const timer = setTimeout(() => {
      void navigate({
        search: (prev) => ({
          ...prev,
          q: normalized === '' ? undefined : normalized,
        }),
        replace: true,
      })
    }, DEBOUNCE_MS)
    return () => clearTimeout(timer)
  }, [isComposing, isTooLong, normalized, q, navigate])

  function handleSortChange(next: string) {
    const value =
      TIER_BOARD_SORTS.find((candidate) => candidate === next) ?? 'recommended'
    void navigate({
      search: (prev) => ({
        ...prev,
        sort: value === 'recommended' ? undefined : value,
      }),
      replace: true,
    })
  }

  function handleMineToggle() {
    void navigate({
      search: (prev) => ({ ...prev, mine: isMine ? undefined : 1 }),
      replace: true,
    })
  }

  return (
    <div
      data-page="tier-list"
      className="mx-auto flex w-full max-w-300 flex-col gap-4 sm:gap-6"
    >
      <div className="flex flex-wrap items-center justify-between gap-3 sm:items-end sm:gap-4">
        <div className="flex min-w-0 flex-1 flex-col gap-1.5">
          <h1 className="font-heading text-primary text-xl font-bold sm:text-3xl">
            {t('tierList.name')}
          </h1>
          <p className="text-secondary text-base max-sm:hidden">
            {t('tierList.list.lead')}
          </p>
        </div>
        <MyTierBoardButton />
      </div>
      <div className="flex flex-wrap items-start gap-3">
        <search className="min-w-0 flex-[999_1_20rem]">
          <label className="border-border bg-surface flex h-11 items-center gap-2 rounded-md border px-3.5">
            <Icon icon="search" size="sm" />
            <span className="sr-only">{t('tierList.list.searchLabel')}</span>
            <input
              type="search"
              value={buffer}
              onChange={(event) => setBuffer(event.target.value)}
              onCompositionStart={() => setIsComposing(true)}
              onCompositionEnd={() => setIsComposing(false)}
              placeholder={t('tierList.list.searchPlaceholder')}
              className="text-primary placeholder:text-secondary min-w-0 flex-1 bg-transparent text-base outline-none"
            />
          </label>
          {isTooLong && (
            <p role="alert" className="text-error mt-1.5 text-sm">
              {t('tierList.list.queryTooLong', { max: QUERY_MAX_LENGTH })}
            </p>
          )}
        </search>
        <button
          type="button"
          aria-pressed={isMine}
          className="border-border bg-surface text-primary aria-pressed:border-accent aria-pressed:bg-accent aria-pressed:text-on-accent h-11 shrink-0 rounded-md border px-3.5 text-base font-bold"
          onClick={handleMineToggle}
        >
          {t('tierList.list.mineToggle')}
        </button>
        <div className="flex items-center gap-2 max-sm:ml-auto">
          <span aria-hidden className="text-secondary text-sm">
            {t('tierList.list.sort.label')}
          </span>
          <Selector
            label={t('tierList.list.sort.label')}
            isLabelHidden
            size="lg"
            value={sort}
            onChange={handleSortChange}
            options={TIER_BOARD_SORTS.map((value) => ({
              value,
              label: t(SORT_KEYS[value]),
            }))}
          />
        </div>
      </div>
      <TierBoardList sort={sort} q={q} mine={isMine} />
    </div>
  )
}
