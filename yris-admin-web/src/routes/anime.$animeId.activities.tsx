import { useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  DEFAULT_ACTIVITY_REQUEST,
  commandPageQueryOptions,
  transitionPageQueryOptions,
} from '@/api/activities'
import { revealActivitiesQueryOptions } from '@/api/name-reveals'
import { workspaceTabLabel } from '@/lib/workspace-tabs'
import {
  ActivitySubTabs,
  activityPanelId,
  activityTabId,
} from './-activities/ActivitySubTabs'
import type { ActivitySubTab } from './-activities/ActivitySubTabs'
import { CommandsPanel } from './-activities/CommandsPanel'
import { RevealActivityPanel } from './-activities/RevealActivityPanel'
import { ScopeBanner } from './-activities/ScopeBanner'
import { TransitionsPanel } from './-activities/TransitionsPanel'

/** 탭 이름은 탭바와 같은 상수를 읽는다 — 문자열 재선언 금지. */
const SECTION_TITLE = workspaceTabLabel('/anime/$animeId/activities')

/**
 * `활동 기록` 탭 — 서브 탭 셸을 세우고 목록 하나를 갈아 끼운다(SD-1). 주소는 이 하나이고 어떤 조작도
 * 주소를 바꾸지 않는다(SD-6) — 새로고침하면 명령 기록 · 필터 없음 · 1페이지로 돌아간다.
 *
 * 로더를 두지 않는다. 필터·페이지가 패널 안 상태라 로더가 미리 받을 조건이 없고, 첫 조회는 패널이
 * 마운트되며 나간다. 세 패널은 한 번에 하나만 마운트되고, 되돌아온 패널은 처음 상태다(SD-1).
 */
export const Route = createFileRoute('/anime/$animeId/activities')({
  component: AnimeActivitiesPage,
})

function AnimeActivitiesPage() {
  const { animeId } = Route.useParams()
  const [subTab, setSubTab] = useState<ActivitySubTab>('commands')
  // 탭 이름 옆 전체 건수 — 필터 없음·1페이지 조회를 패널과 같은 키로 관측한다. 진입 시 요청은 하나이고
  // (중복 제거), 요약은 필터를 보지 않으므로 어느 조회에서 읽어도 같은 값이다.
  const { data: firstCommands } = useQuery(
    commandPageQueryOptions(animeId, DEFAULT_ACTIVITY_REQUEST),
  )
  // 전이 건수는 그 패널이 한 번 조회된 뒤부터 보인다 — 명령 기록만 열어 둔 동안 전이 조회를 미리
  // 돌리지 않는다(SPEC-FDH-144-transitions §2). `enabled: false`는 요청은 내지 않고 캐시만 본다.
  const { data: firstTransitions } = useQuery({
    ...transitionPageQueryOptions(animeId, DEFAULT_ACTIVITY_REQUEST),
    enabled: false,
  })

  // 공개 회차 건수도 그 패널이 한 번 조회된 뒤부터 보인다 — 전이와 같은 규칙이다.
  const { data: firstReveals } = useQuery({
    ...revealActivitiesQueryOptions(Number(animeId), 1),
    enabled: false,
  })

  const counts = {
    commands: firstCommands?.summary.totalCount ?? null,
    transitions: firstTransitions?.summary.totalCount ?? null,
    reveals: firstReveals?.page.totalCount ?? null,
  }

  return (
    <div className="flex flex-col gap-5">
      <section
        aria-label={SECTION_TITLE}
        className="border-border bg-surface flex flex-col rounded-lg border"
      >
        <div className="flex flex-col gap-3 px-[22px] pt-5">
          <h2 className="text-primary text-[17px] font-bold">
            {SECTION_TITLE}
          </h2>
          <ActivitySubTabs
            selected={subTab}
            onSelect={setSubTab}
            counts={counts}
          />
        </div>

        <div
          role="tabpanel"
          id={activityPanelId(subTab)}
          aria-labelledby={activityTabId(subTab)}
        >
          {subTab === 'commands' && <CommandsPanel animeId={animeId} />}
          {subTab === 'transitions' && <TransitionsPanel animeId={animeId} />}
          {subTab === 'reveals' && (
            <RevealActivityPanel animeId={Number(animeId)} />
          )}
        </div>
      </section>

      <ScopeBanner />
    </div>
  )
}
