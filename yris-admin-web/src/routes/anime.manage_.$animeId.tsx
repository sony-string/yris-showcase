import { useCallback, useState } from 'react'
import {
  createFileRoute,
  useNavigate,
  useRouterState,
} from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  animePresentationQueryOptions,
  plotBasisQueryOptions,
  registrationPrefillQueryOptions,
} from '@/api/anime'
import { RegistrationForm } from './-anime-registration/RegistrationForm'
import {
  emptyFormValues,
  toFormValues,
} from './-anime-registration/registration-form-state'
import { titlesFromPresentation } from './-anime-registration/use-anime-titles'
import { useAutoCover } from './-anime-registration/use-auto-cover'

/**
 * 작품 설정 편집 화면 (SPEC-FDH-135-form §1 — `mode: 'edit'`).
 *
 * ⚠ **파일명의 밑줄(`manage_`)은 필수다.** 없으면 이 라우트가 `/anime/manage`(목록)의
 * 자식이 되고, 목록에는 `<Outlet/>`이 없어 이 화면이 아예 그려지지 않는다(ARCH §3).
 * 밑줄이 그 중첩만 끊고 URL(`/anime/manage/:animeId`)은 그대로 둔다 — 생성된
 * `routeTree.gen.ts`에서 이 라우트의 `getParentRoute`가 `rootRouteImport`인지로 확인한다.
 *
 * 프리필은 라우터 pending으로 기다린다(§3.3) — `loader`가 먼저 받아 두므로 컴포넌트가
 * 로딩 상태를 그릴 일이 없다. **이 엔드포인트는 이 스토리가 만들지 않는다**(소유는
 * ARCH-FDH-137 §5, 구현은 FDH-159 — SD-12).
 *
 * 등록 설정이 실리지 않은 작품(미완성 등록)은 프리필이 `null`이다 — 빈 폼으로 열고, 저장이 곧
 * 등록 설정 재시도다(SPEC-FDH-135-list-ui §2 · SD-1).
 *
 * 작품 제목·현재 커버·영어 갈림은 표시 정보(`GET …/presentation`)에서 읽는다 — 프리필과 함께 받아
 * 둔다(SPEC-FDH-135-form §2). 등록 설정 응답에는 커버가 없다 — 그쪽에서 읽으면 늘 「없음」이다.
 *
 * 회차별 줄거리 원천도 함께 받는다(SPEC-FDH-135-plot-basis-ui §3) — 자막 보충이 꺼진 작품도 받는다.
 * 켜는 순간 회차 목록이 서야 하고, 회차 지정은 이 목록으로 맞춘 값으로 열어야 열기만 해서는 «변경됨»이
 * 되지 않는다.
 */
export const Route = createFileRoute('/anime/manage_/$animeId')({
  loader: ({ context, params }) =>
    Promise.all([
      context.queryClient.ensureQueryData(
        registrationPrefillQueryOptions(Number(params.animeId)),
      ),
      context.queryClient.ensureQueryData(
        animePresentationQueryOptions(Number(params.animeId)),
      ),
      context.queryClient.ensureQueryData(
        plotBasisQueryOptions(Number(params.animeId)),
      ),
    ]),
  component: AnimeRegistrationEditPage,
})

function AnimeRegistrationEditPage() {
  const { animeId } = Route.useParams()
  const id = Number(animeId)
  // 로더가 채워 둔 캐시를 그대로 읽는다 — 같은 키라 재조회가 나가지 않는다.
  const { data } = useQuery(registrationPrefillQueryOptions(id))
  const { data: presentation } = useQuery(animePresentationQueryOptions(id))
  const { data: plotBasis } = useQuery(plotBasisQueryOptions(id))
  const navigate = useNavigate()
  // 등록이 넘긴 기본 커버 표시(SD-4) — 한 번짜리라 읽고 기록에서 지운다(같이보기 기본 포스터 선례).
  const autoCoverRequested = useRouterState({
    select: (state) => state.location.state.animeAutoCover === true,
  })
  // 등록 뒤 못 저장한 제목 — 처음 그릴 때 한 번 집어 둔다. 기록은 기본 커버 표시와 함께 지워진다.
  const routedUnsavedTitles = useRouterState({
    select: (state) => state.location.state.animeUnsavedTitles,
  })
  // 같은 라우트에서 다른 작품으로 옮겨도 컴포넌트가 재사용된다 — 집은 작품에만 쓴다.
  const [unsaved] = useState(() => ({
    animeId: id,
    titles: routedUnsavedTitles,
  }))
  const unsavedTitles = unsaved.animeId === id ? unsaved.titles : undefined
  const clearAutoCoverRequest = useCallback(() => {
    void navigate({
      to: '.',
      search: (previous) => previous,
      // 두 표시를 한 번에 지운다 — 따로 지우면 뒤 이동이 앞 이동 전의 기록을 펼쳐 되살린다.
      state: (previous) => ({
        ...previous,
        animeAutoCover: undefined,
        animeUnsavedTitles: undefined,
      }),
      replace: true,
      resetScroll: false,
      ignoreBlocker: true,
    })
  }, [navigate])
  const autoCover = useAutoCover(id, {
    requested: autoCoverRequested,
    clearRequest: clearAutoCoverRequest,
  })

  if (
    data === undefined ||
    presentation === undefined ||
    plotBasis === undefined
  )
    return null

  return (
    <>
      <h1 className="text-primary text-[26px] font-bold">작품 설정 편집</h1>
      {data === null && (
        <p
          role="note"
          className="border-border text-primary rounded-md border px-4 py-3 text-[13px]"
        >
          등록 설정이 실리지 않은 작품입니다 — 저장하면 등록 설정을 싣습니다
        </p>
      )}
      <RegistrationForm
        mode="edit"
        animeId={id}
        // 프리필이 바뀌면 폼을 새로 세운다 — 폼 값은 로컬 복사본이라 키 없이는 갱신되지 않는다.
        key={id}
        initialValues={
          data === null
            ? emptyFormValues()
            : toFormValues(data, plotBasis.episodes)
        }
        plotBasisEpisodes={plotBasis.episodes}
        coverAssetUrl={presentation.coverAssetUrl}
        initialTitles={titlesFromPresentation(presentation)}
        unsavedTitles={unsavedTitles}
        titleDivergence={
          presentation.titleEnDiverged && presentation.collectedTitleEn !== null
            ? { collectedTitleEn: presentation.collectedTitleEn }
            : null
        }
        autoCover={autoCover}
      />
    </>
  )
}
