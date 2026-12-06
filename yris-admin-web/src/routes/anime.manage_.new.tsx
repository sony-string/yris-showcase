import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { RegistrationForm } from './-anime-registration/RegistrationForm'

/**
 * 작품 등록 화면 (SPEC-FDH-135-form §1 — `mode: 'create'`).
 *
 * ⚠ **파일명의 밑줄(`manage_`)은 필수다.** 없으면 이 라우트가 `/anime/manage`(목록)의 자식이
 * 되고, 목록에는 `<Outlet/>`이 없어 이 화면이 그려지지 않는다. 리터럴 `new`가 편집 라우트의
 * `$animeId`보다 먼저 맞는다(SPEC-FDH-135-list-ui §3).
 *
 * 이동을 폼이 아니라 여기서 하는 것은, 등록 성공의 «다음 화면»이 라우팅 결정이라서다.
 * 폼은 발급된 식별자만 올린다.
 */
export const Route = createFileRoute('/anime/manage_/new')({
  component: AnimeRegistrationPage,
})

function AnimeRegistrationPage() {
  const navigate = useNavigate()

  return (
    <>
      <h1 className="text-primary text-[26px] font-bold">작품 등록</h1>
      <RegistrationForm
        mode="create"
        onRegistered={(animeId, unsavedTitles) =>
          void navigate({
            to: '/anime/manage/$animeId',
            params: { animeId: String(animeId) },
            // 편집 화면이 TMDB 포스터 첫 장으로 기본 커버를 만든다(SD-4). 제목 저장이 실패했으면
            // 못 저장한 제목을 같이 넘긴다 — 사람이 편집 화면에서 다시 넣지 않게.
            state: { animeAutoCover: true, animeUnsavedTitles: unsavedTitles },
          })
        }
      />
    </>
  )
}
