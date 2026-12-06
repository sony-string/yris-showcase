import { useCallback, useEffect } from 'react'
import {
  createFileRoute,
  notFound,
  redirect,
  useRouterState,
} from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import {
  cowatchTitleQueryOptions,
  netflixConfigQueryOptions,
} from '@/api/cowatch-titles'
import { AreaError } from '@/components/AreaError'
import { LinkStepPanel } from './-cowatch-titles/LinkStepPanel'
import { OttStepPanel } from './-cowatch-titles/OttStepPanel'
import { ReviewStepPanel } from './-cowatch-titles/ReviewStepPanel'
import { TitleHeader } from './-cowatch-titles/TitleHeader'
import { TitleStepper } from './-cowatch-titles/TitleStepper'
import { TmdbStepPanel } from './-cowatch-titles/TmdbStepPanel'
import { stepStates } from './-cowatch-titles/display'
import type { StepNumber } from './-cowatch-titles/display'
import { COWATCH_MESSAGES, isSlug } from './-cowatch-titles/messages'
import { useAutoPoster } from './-cowatch-titles/use-auto-poster'
import { useNetflixExtension } from './-cowatch-titles/use-netflix-extension'
import { useNetflixPreview } from './-cowatch-titles/use-netflix-preview'
import { useTitleWrites } from './-cowatch-titles/use-title-writes'
import { useCoupangPlayPreview } from './-cowatch-titles/use-coupang-play-preview'
import { useTvingPreview } from './-cowatch-titles/use-tving-preview'

const titleSearchSchema = z.object({
  step: z.coerce.number().int().min(1).max(4).catch(1),
  /**
   * ② 탭(SPEC-FDH-409-admin §3.11) — `netflix` | `tving` | `coupang-play`. 모르는 값·없음은 넷플릭스
   * (`step` `.catch` 선례). 영화 작품의 TVING 탭은 직접 넣기만 그리고, 쿠팡플레이 탭은 없다(넷플릭스로).
   */
  ott: z.enum(['netflix', 'tving', 'coupang-play']).optional().catch(undefined),
})

export const Route = createFileRoute('/cowatch/titles/$cowatchTitleId')({
  // 형식이 틀린 주소는 서버에 묻지 않는다 — 존재하지 않는 페이지다.
  beforeLoad: ({ params }) => {
    const id = Number(params.cowatchTitleId)
    if (
      !/^\d+$/.test(params.cowatchTitleId) ||
      !Number.isSafeInteger(id) ||
      id < 1
    ) {
      throw notFound()
    }
  },
  validateSearch: titleSearchSchema,
  /**
   * 로더는 작품 조회 **하나만** 받는다(NFR-1) — Wikidata 요청과 확장 연결은 ②에 들어설 때 화면이 낸다.
   * 없는 작품은 목록으로 기록 없이 되돌린다. 그 밖의 실패는 화면 안에서 다시 시도한다.
   */
  loader: async ({ context, params }) => {
    try {
      await context.queryClient.ensureQueryData(
        cowatchTitleQueryOptions(Number(params.cowatchTitleId)),
      )
    } catch (error) {
      if (isSlug(error, 'cowatch-title-not-found')) {
        throw redirect({
          to: '/cowatch/titles',
          search: { page: 1 },
          replace: true,
          state: { cowatchTitleNotFound: true },
        })
      }
    }
  },
  component: CowatchTitlePage,
})

/**
 * 같이보기 작품 화면 — 스테퍼로 ①~④를 자유롭게 오간다(SD-10).
 *
 * 쓰기 훅·미리 모으기·어드민 넷플릭스 확장은 **이 라우트가** 든다. 단계 패널은 오갈 때마다 새로
 * 서지만, 진행 중인 확장 작업과 수집은 여기서 끝나 응답으로 캐시와 요약을 바꾼다(§3.2·§5). 화면을
 * 떠나면 확장 작업은 버려지고 아무것도 올라가지 않는다.
 *
 * 작품 추가가 넘긴 기본 포스터 표시(`cowatchAutoPoster`)도 여기서 읽는다 — 표시를 지우고 TMDB 배경
 * 첫 장으로 두 칸 포스터를 한 번 만든다(SD-34). 표시 없이 들어온 화면은 만들지 않는다.
 */
function CowatchTitlePage() {
  const { cowatchTitleId } = Route.useParams()
  const { step, ott } = Route.useSearch()
  const navigate = Route.useNavigate()
  const id = Number(cowatchTitleId)
  const title = useQuery(cowatchTitleQueryOptions(id))
  // 넷플릭스 등록 쿼리 설정은 진입 때 한 번 받아 둔다(로더 밖) — 확장 작업이 그 값을 싣는다(LD-4).
  useQuery(netflixConfigQueryOptions())
  const extension = useNetflixExtension()
  const preview = useNetflixPreview(id, extension)
  // TVING 검색·묶음·미리보기도 라우트가 든다 — 탭·단계를 옮겨도 미리보기가 남는다(§3.11).
  const tvingPreview = useTvingPreview(id, extension)
  // 쿠팡플레이 모으기·미리보기도 라우트가 든다(TVING과 같은 규칙).
  const coupangPlayPreview = useCoupangPlayPreview(id, extension)
  const writes = useTitleWrites(id, {
    extension,
    onWriteStart: (kind) => {
      // 기본 포스터의 올리기는 ② 미리 모은 결과와 상관없다 — 막 추가한 작품의 자동 미리 모으기를
      // 치우지 않는다. 그 밖의 쓰기는 지난 기본 포스터 안내도 거둔다.
      if (autoPoster.isActive()) return
      autoPoster.dismiss()
      if (kind !== 'netflix-attach') preview.reset()
      // 다른 쓰기가 시작되면 TVING 미리보기도 비운다 — 붙이기는 그 미리보기를 올리는 중이다(§5.8).
      if (kind !== 'tving-attach') tvingPreview.reset()
      if (kind !== 'coupang-play-attach') coupangPlayPreview.reset()
    },
    onAttached: () => preview.reset(),
    onTvingAttached: () => tvingPreview.finish(),
    onCoupangPlayAttached: () => coupangPlayPreview.finish(),
  })
  const autoPosterRequested = useRouterState({
    select: (state) => state.location.state.cowatchAutoPoster === true,
  })
  // 표시는 한 번짜리다 — 기록에서 지워 새로고침·뒤로 가기로 다시 만들지 않는다(문의 목록 선례).
  const clearAutoPosterRequest = useCallback(() => {
    void navigate({
      search: (previous) => previous,
      state: (previous) => ({ ...previous, cowatchAutoPoster: undefined }),
      replace: true,
      resetScroll: false,
      ignoreBlocker: true,
    })
  }, [navigate])
  const autoPoster = useAutoPoster(id, writes, {
    requested: autoPosterRequested,
    clearRequest: clearAutoPosterRequest,
  })

  // 쓰기 실패 뒤 다시 읽은 작품이 사라졌으면(다른 어드민이 지움) 목록으로 되돌린다.
  const isGone = isSlug(title.error, 'cowatch-title-not-found')
  useEffect(() => {
    if (!isGone) return
    void navigate({
      to: '/cowatch/titles',
      search: { page: 1 },
      replace: true,
      state: { cowatchTitleNotFound: true },
      ignoreBlocker: true,
    })
  }, [isGone, navigate])

  if (title.data === undefined) {
    return title.isError ? (
      <section>
        <AreaError
          area="같이보기 작품"
          message={COWATCH_MESSAGES.loadFailed}
          onRetry={() => void title.refetch()}
        />
      </section>
    ) : (
      <p className="text-secondary py-16 text-center text-[13px]">
        {COWATCH_MESSAGES.loading}
      </p>
    )
  }

  const data = title.data
  const states = stepStates(data)
  const current = step as StepNumber

  return (
    <section className="flex flex-col gap-5">
      <TitleHeader
        title={data}
        currentState={states[current - 1]}
        writes={writes}
        autoPoster={autoPoster}
      />
      <TitleStepper current={current} states={states} cowatchTitleId={id} />
      {current === 1 && <TmdbStepPanel title={data} writes={writes} />}
      {current === 2 && (
        <OttStepPanel
          title={data}
          ott={ott ?? 'netflix'}
          writes={writes}
          preview={preview}
          tvingPreview={tvingPreview}
          coupangPlayPreview={coupangPlayPreview}
          extension={extension}
        />
      )}
      {current === 3 && <LinkStepPanel title={data} writes={writes} />}
      {current === 4 && <ReviewStepPanel title={data} writes={writes} />}
    </section>
  )
}
