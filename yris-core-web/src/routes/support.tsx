import { useEffect, useRef, useState } from 'react'
import {
  createFileRoute,
  useNavigate,
  useRouterState,
} from '@tanstack/react-router'
import {
  keepPreviousData,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Spinner } from '@astryxdesign/core/Spinner'
import { z } from 'zod'
import {
  currentInquiryScope,
  inquiryCategoriesQueryOptions,
  inquiryFormQueryOptions,
} from '@/api/inquiry'
import { InlineFailure } from '@/components/InlineFailure'
import { InquiryDone } from '@/components/inquiry/InquiryDone'
import { InquiryForm } from '@/components/inquiry/InquiryForm'
import { isCategoryNotFound } from '@/components/inquiry/inquiry-errors'
import { useLanguage } from '@/hooks/use-language'
import { ensureBootSession } from '@/lib/boot-session'
import { currentLanguage } from '@/lib/i18n'
import { useAuthStore } from '@/stores/auth-store'
import type {
  InquiryCategory,
  InquiryFormDefinition,
  InquiryScope,
} from '@/schemas/inquiry'
import {
  SupportCategoryHint,
  SupportCategoryList,
} from './-SupportCategoryList'
import { track, type InquiryViewFrom } from '@/lib/analytics'
import { useDocumentHead } from '@/hooks/use-document-head'

/** 카테고리 슬러그의 모양 — 주소창에서 사람이 고칠 수 있는 값이라 형식부터 거른다. */
const CATEGORY_SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/

const supportSearchSchema = z.object({
  // 형식이 틀리면 조용히 버린다 — 오타난 주소가 오류 화면이 될 이유가 없다.
  category: z.string().max(32).regex(CATEGORY_SLUG).optional().catch(undefined),
  // 검색 결과 없음에서 넘어올 때의 작품명. 작품 추가 요청 폼의 첫 값이 된다.
  animeTitle: z.string().max(200).optional().catch(undefined),
})

/**
 * 고객센터 — 창구를 고르고 그 창구의 폼을 채운다.
 *
 * `beforeLoad`에서 부팅 세션을 기다리는 이유는 가드가 아니라 **경로 판정**이다: 목록도 폼도
 * 회원·비회원이 서로 다른 엔드포인트라, 세션이 확정되기 전에 부르면 로그인 사용자가 비회원
 * 목록을 받고 refresh가 끝난 뒤 한 번 더 부르게 된다.
 *
 * 고른 창구의 정본은 search param 하나다. 로컬 상태로 들면 뒤로가기·새로고침·로그인 복귀가
 * 저마다 다른 복원 규칙을 갖게 된다.
 */
export const Route = createFileRoute('/support')({
  validateSearch: supportSearchSchema,
  beforeLoad: async ({ search }) => {
    await ensureBootSession(search.auth === undefined)
  },
  // 실패는 라우터가 아니라 목록 자리의 인라인 오류가 맡는다 — 창구 목록을 못 받았다고 해서
  // 페이지 전체가 오류 화면이 될 일은 아니다.
  loader: ({ context }) =>
    context.queryClient
      .ensureQueryData(
        inquiryCategoriesQueryOptions(currentLanguage(), currentInquiryScope()),
      )
      .catch(() => undefined),
  component: SupportPage,
})

function SupportPage() {
  const { t } = useTranslation()
  useDocumentHead({
    title: t('meta.support.title'),
    description: t('meta.support.description'),
    isIndexable: true,
  })
  const language = useLanguage()
  const navigate = useNavigate({ from: Route.fullPath })
  const queryClient = useQueryClient()
  const { category, animeTitle } = Route.useSearch()
  const isMember = useAuthStore(
    (state) => state.isSessionResolved && state.accessToken !== null,
  )
  const scope = isMember ? 'member' : 'visitor'
  // 완료는 그 창구의 상태다 — 다른 창구로 옮기면 다시 입력 화면이어야 한다.
  const [doneSlug, setDoneSlug] = useState<string | null>(null)
  const isFromAnimeList = useRouterState({
    select: (state) => state.location.state.inquiryFromAnimeList === true,
  })
  // 방문 분석 — 폼까지 온 길. 창구를 고르면 그 뒤로는 고른 길이다(주소 교체가 이동 상태를 지운다).
  const viewFromRef = useRef<InquiryViewFrom>(
    isFromAnimeList ? 'anime_list' : 'direct',
  )
  /** 창구별로 폼을 처음 본 때의 정보 — 폼 열람을 창구마다 한 번 세고, 제출에 같은 값을 싣는다. */
  const formViewsRef = useRef(
    new Map<string, { viewFrom: InquiryViewFrom; titlePrefilled: boolean }>(),
  )

  const categories = useQuery({
    ...inquiryCategoriesQueryOptions(language, scope),
    // 언어를 바꾸면 조회 키가 갈린다. 그때 목록이 잠깐 비면 고른 창구가 "없는 창구"가 되어
    // 폼이 통째로 사라지고, 쓰던 입력도 함께 사라진다 — 새 목록이 올 때까지 이전 목록을 든다.
    placeholderData: keepPreviousData,
  })
  const selected = categories.data?.categories.find(
    (entry) => entry.slug === category,
  )
  // 완료 판정은 아래 폼 자리와 **같은 값**을 본다. 주소의 창구 이름으로 판정하면 목록이 잠깐
  // 비어 고른 창구를 못 찾는 순간 창구 줄은 걷히고 폼도 없는, 안내 상자만 남은 화면이 나온다.
  const isDone = doneSlug !== null && doneSlug === selected?.slug

  const form = useQuery({
    ...inquiryFormQueryOptions(language, scope, selected?.slug ?? ''),
    enabled: selected !== undefined,
    // 언어를 바꾸면 조회 키가 갈려 새 정의를 받는데, 그 사이 폼이 사라지면 쓰던 입력도 함께
    // 사라진다. 같은 창구의 이전 정의를 그대로 들고 있어 폼이 마운트를 유지하게 한다.
    // 창구가 바뀔 때는 이어받지 않는다 — 새 창구 자리에 이전 창구의 칸이 잠깐 보인다.
    placeholderData: (previous?: InquiryFormDefinition) =>
      previous?.slug === selected?.slug ? previous : undefined,
  })

  /**
   * 검색어에서 온 작품명은 **폼을 처음 열 때 한 번**만 쓴다.
   *
   * 주소에 남겨 두면 다른 창구에 들렀다 돌아올 때마다 사용자가 고쳐 쓴 값이 검색어로 되돌아간다.
   * 폼은 이미 그 값을 자기 상태로 들었으므로, 여기서 주소만 걷어도 입력은 그대로 남는다.
   */
  useEffect(() => {
    if (animeTitle === undefined || form.data === undefined) return
    if (
      !form.data.fields.some((field) => field.name === 'requestedAnimeTitle')
    ) {
      return
    }
    void navigate({
      search: (previous) => ({ ...previous, animeTitle: undefined }),
      replace: true,
    })
  }, [animeTitle, form.data, navigate])

  useEffect(() => {
    if (form.data === undefined || formViewsRef.current.has(form.data.slug)) {
      return
    }
    const view = {
      viewFrom: viewFromRef.current,
      titlePrefilled:
        animeTitle !== undefined &&
        form.data.fields.some((field) => field.name === 'requestedAnimeTitle'),
    }
    formViewsRef.current.set(form.data.slug, view)
    track('inquiry_form_view', {
      inquiry_category: form.data.slug,
      view_from: view.viewFrom,
      title_prefilled: view.titlePrefilled,
    })
  }, [animeTitle, form.data])

  // 폼을 여는 사이 창구가 숨겨진 경우다 — 목록이 사실과 어긋났으니 다시 받는다.
  useEffect(() => {
    if (!isCategoryNotFound(form.error)) return
    void queryClient.invalidateQueries({ queryKey: ['inquiry-categories'] })
  }, [form.error, queryClient])

  function handlePick(picked: InquiryCategory) {
    viewFromRef.current = 'category_pick'
    track('inquiry_category_select', { inquiry_category: picked.slug })
    void navigate({
      search: (previous) => ({ ...previous, category: picked.slug }),
      replace: true,
    })
  }

  return (
    /* 시안은 회색 바탕 위 흰 카드다 — 셸이 흰 바탕(surface)이라 이 페이지에서만 뒤집는다.

       바탕을 여기서 칠하지 않고 `data-page`로 셸에 알린다. 이 자리에서 칠하면 칠해지는 높이가
       이 요소의 내용 높이뿐인데, 셸의 본문 영역은 창을 채우도록 늘어난다 — 창구를 고르기 전처럼
       내용이 짧으면 그 차이만큼 아래가 셸의 흰 바탕으로 비친다. 바탕의 주인을 늘어나는 쪽으로
       옮기면 높이를 맞출 필요가 없어진다. */
    <div data-page="support" className="-my-8 py-20">
      <section className="mx-auto flex w-full max-w-[640px] flex-col gap-6">
        {/* 제목·부제는 카드 밖 위다(시안 `page-head`). */}
        <header className="flex flex-col gap-1">
          <h1 className="text-primary font-heading text-2xl font-bold">
            {t('support.page.title')}
          </h1>
          <p className="text-secondary text-sm">
            {t(
              scope === 'member'
                ? 'support.page.subtitle.member'
                : 'support.page.subtitle.visitor',
            )}
          </p>
        </header>

        {/* 창구 고르기와 폼이 한 카드 안에 있다(시안 `form-card` 640×패딩 32). */}
        <div className="bg-surface flex flex-col gap-8 rounded-2xl p-8">
          {/* 접수가 끝나면 카드가 통째로 완료 안내가 된다 — 창구 줄도 함께 걷힌다(시안).
              다시 문의할 사람은 메인으로 돌아갔다가 다시 들어온다. */}
          {isDone ? null : (
            <div className="flex flex-col gap-4">
              <h2 className="text-primary text-sm font-bold">
                {t('support.page.categoryLabel')}
              </h2>

              {categories.isError ? (
                <InlineFailure
                  message={t('common.error.temporary')}
                  retryLabel={t('common.retry')}
                  onRetry={() => void categories.refetch()}
                />
              ) : (
                <SupportCategoryList
                  categories={categories.data?.categories ?? []}
                  selectedSlug={selected?.slug}
                  onPick={handlePick}
                />
              )}
            </div>
          )}

          {selected === undefined ? (
            <SupportCategoryHint />
          ) : doneSlug === selected.slug ? (
            <InquiryDone variant="page" />
          ) : (
            <SupportFormArea
              slug={selected.slug}
              scope={scope}
              animeTitle={animeTitle}
              form={form}
              onSubmitted={() => {
                setDoneSlug(selected.slug)
                // 서버는 스팸으로 막은 접수도 성공으로 답해서 실제 접수 수보다 조금 많게 셀 수 있다.
                const view = formViewsRef.current.get(selected.slug)
                track('inquiry_submit', {
                  inquiry_category: selected.slug,
                  view_from: view?.viewFrom,
                  title_prefilled: view?.titlePrefilled,
                })
              }}
            />
          )}
        </div>
      </section>
    </div>
  )
}

/** 폼 자리의 네 모습 — 로딩·이용 불가·조회 오류·입력. */
function SupportFormArea({
  slug,
  scope,
  animeTitle,
  form,
  onSubmitted,
}: {
  slug: string
  scope: InquiryScope
  animeTitle?: string
  form: UseQueryResult<InquiryFormDefinition>
  onSubmitted: () => void
}) {
  const { t } = useTranslation()

  if (isCategoryNotFound(form.error)) {
    return (
      <p role="status" className="text-primary text-sm">
        {t('support.error.unavailable')}
      </p>
    )
  }
  if (form.isError) {
    return (
      <InlineFailure
        message={t('common.error.temporary')}
        retryLabel={t('common.retry')}
        onRetry={() => void form.refetch()}
      />
    )
  }
  if (form.data === undefined) {
    return (
      <div
        role="status"
        aria-label={t('common.loading')}
        className="flex min-h-40 items-center justify-center"
      >
        <Spinner />
      </div>
    )
  }

  return (
    <InquiryForm
      // 창구를 바꾸면 폼을 새로 만든다 — 이전 입력이 남아 다른 창구로 흘러가지 않는다.
      key={slug}
      definition={form.data}
      scope={scope}
      slug={slug}
      initial={
        animeTitle === undefined
          ? undefined
          : { requestedAnimeTitle: animeTitle }
      }
      onSubmitted={onSubmitted}
    />
  )
}
