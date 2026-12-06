import { Link, createFileRoute } from '@tanstack/react-router'
import { AnimeManageList } from './-anime-manage/AnimeManageList'

export const Route = createFileRoute('/anime/manage')({
  component: AnimeManagePage,
})

/**
 * 작품 관리 첫 화면 — 등록된 작품 목록(SPEC-FDH-135-list-ui §2).
 *
 * 셸은 손대지 않는다 — 이 파일의 `Route.component`만 채운다(ARCH-FDH-131 §6 ②).
 */
function AnimeManagePage() {
  return (
    <>
      <div className="flex items-center justify-between gap-4">
        {/* 제목은 사이드바 메뉴 라벨과 같은 문면을 유지한다 — 셸이 그 대응으로 서 있다(FDH-131). */}
        <h1 className="text-primary text-[26px] font-bold">작품 관리</h1>
        <Link
          to="/anime/manage/new"
          className="bg-accent text-on-accent rounded-full px-4 py-2 text-[13px] font-bold"
        >
          작품 등록
        </Link>
      </div>
      <AnimeManageList />
    </>
  )
}
