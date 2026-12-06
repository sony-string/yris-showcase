import { useRef } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useEventNoticeSnackbar } from './-event/use-event-notice-snackbar'
import { KurumiCoverNav } from './-event-kurumi/KurumiCoverNav'
import { KurumiRibbon, KurumiWave } from './-event-kurumi/KurumiDecor'
import { KurumiSourceNote } from './-event-kurumi/KurumiFrame'
import { KurumiHero } from './-event-kurumi/KurumiHero'
import { useKurumiHead } from './-event-kurumi/use-kurumi-head'
import { useKurumiNotify } from './-event-kurumi/use-kurumi-snackbar'

/**
 * 쿠루미 이벤트 표지(`/event/kurumi`) — 리본·표지(제목·소개·공유하기·캐릭터 자리)·물결 아래에 게임 고르기 큰
 * 버튼 둘(FX 시뮬레이터 · 투자 성향 테스트), 맨 아래 출처 줄이다.
 */
export const Route = createFileRoute('/event/kurumi/')({
  component: KurumiCoverPage,
})

function KurumiCoverPage() {
  const notify = useKurumiNotify()
  const gamesRef = useRef<HTMLUListElement>(null)
  useKurumiHead()
  // 설문 공지(#237) — 표지에 들어오자마자 띄운다.
  useEventNoticeSnackbar('cover', gamesRef)

  return (
    <div className="flex flex-1 flex-col">
      <KurumiRibbon />
      <KurumiHero onNotify={notify} />
      <KurumiWave />
      <KurumiCoverNav gamesRef={gamesRef} />
      <KurumiSourceNote />
    </div>
  )
}
