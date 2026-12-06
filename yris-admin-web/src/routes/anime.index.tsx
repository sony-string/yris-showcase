import { useState } from 'react'
import { Link, createFileRoute } from '@tanstack/react-router'
import { AnimeSearch } from '@/components/dashboard/AnimeSearch'
import { AnimeTable } from '@/components/dashboard/AnimeTable'
import { SummaryTiles } from '@/components/dashboard/SummaryTiles'

export const Route = createFileRoute('/anime/')({
  component: AnimeDashboardPage,
})

/**
 * 작품 대시보드 — 요약 타일·작품 목록·검색 세 영역을 배치한다.
 *
 * 세 영역은 각자 자기 조회만 소비하므로 한 영역이 실패해도 나머지는 그대로 동작한다.
 * 로더에서 미리 받아 두지 않는 이유가 이것이다 — 로더가 한 번에 기다리면 실패도 한 번에
 * 온다. 페이지 번호만 이 화면의 로컬 상태다.
 *
 * 목록 패널의 머리(제목·부제·검색)는 목록 조회 상태와 무관하게 늘 그려진다. 목록이
 * 실패해도 검색은 계속 쓸 수 있어야 하므로 검색을 이 자리에서 끼워 넣는다.
 */
function AnimeDashboardPage() {
  const [page, setPage] = useState(1)

  return (
    <div className="flex flex-col gap-5">
      <div className="flex items-start justify-between gap-6">
        <div className="flex flex-col gap-1">
          <h1 className="text-primary text-[26px] font-bold">작품 대시보드</h1>
          <p className="text-secondary text-[13px]">
            파이프라인 모니터링 — 요약 타일과 작품 목록은 20초 주기로 같은 시점
            값으로 갱신됩니다.
          </p>
        </div>
        <Link
          to="/anime/manage/new"
          className="bg-accent text-on-accent shrink-0 rounded-full px-4 py-2 text-[13px] font-bold"
        >
          새 작품 등록
        </Link>
      </div>

      <SummaryTiles />

      <section
        aria-label="작품 목록"
        className="border-border bg-surface flex flex-col gap-5 rounded-lg border px-6 py-6"
      >
        <div className="flex items-start justify-between gap-6">
          <div className="flex flex-col gap-1">
            <h2 className="text-primary text-[17px] font-bold">
              작품 워크스페이스
            </h2>
            <p className="text-secondary text-[13px]">
              행을 클릭하면 그 작품 워크스페이스로 이동합니다.
            </p>
          </div>
          <AnimeSearch />
        </div>

        <AnimeTable page={page} onPageChange={setPage} />
      </section>
    </div>
  )
}
