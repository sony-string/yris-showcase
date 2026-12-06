import { createFileRoute, Outlet, useMatch } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Snackbar } from '@/components/Snackbar'
import { useDocumentHead } from '@/hooks/use-document-head'
import { EventNoticeRoom } from './-event/EventNoticeRoom'
import { KurumiChipBar } from './-event-kurumi/KurumiFrame'
import { KurumiSection } from './-event-kurumi/KurumiSection'
import {
  BODY_FONT,
  KURUMI_THEME,
  SNACKBAR_BAR,
} from './-event-kurumi/kurumi-theme'
import {
  KurumiNotifyContext,
  useKurumiSnackbar,
} from './-event-kurumi/use-kurumi-snackbar'

/**
 * 쿠루미 이벤트(`/event/kurumi/*`)의 틀 — 한 번에 한 화면이다. 화면 이동은 주소 이동(기록에 쌓임)이라 휴대폰 뒤로
 * 가기가 앞 화면으로 돌아간다. 기획 정본은 `temp/urgent-1028/event-v4/PLAN.md`, 화면은 Figma A 「캔디 차트」.
 *
 * | 주소 | 화면 |
 * |---|---|
 * | `/event/kurumi` | 표지 — 히어로 아래 게임 고르기 큰 버튼 둘 |
 * | `/event/kurumi/trade` | 게임 1 「청산이냐 개부자냐」 FX 시뮬레이터(결과 공유 `?r=`) |
 * | `/event/kurumi/quiz` | 게임 2 「내 투자 성향, 누구랑 닮았을까?」 — 오늘의 시장 → 5문항 → 닮은 인물(공유 `?t=`) |
 *
 * 훈수 댓글은 따로 화면이 없다 — 두 게임 결과(내 결과·친구 결과)와 게임 1 인트로 아래에 바로 이어 붙는다
 * (`KurumiComments`, 댓글 줄기는 이벤트 하나에 하나). 이 화면들만 아래로 길어진다.
 *
 * 틀이 맡는 것: 페이지 전용 색·글꼴 변수(`kurumi-theme.ts` — 글꼴 CSS도 그 파일이 읽는다), 구석 Yris 칩 줄(오른쪽
 * 알약은 게임 화면 「처음으로」), 알림 막대 하나, 설문 공지(#237)가 떠 있는 동안의 맨 아래 빈자리. 공지를 언제
 * 띄울지는 화면마다 단계를 보고 건다(`useEventNoticeSnackbar`). 틀은 창 높이를 채우고(`min-h-dvh`) 화면은 칩 줄 아래 남은 높이를
 * 바탕으로 채운다.
 *
 * 성향 테스트 화면 주소가 `/test`가 아니라 `/quiz`인 이유: 라우트 파일 `event.kurumi.test.tsx`는 테스트 파일 이름
 * 규칙(`*.test.tsx`)에 걸려 라우트 생성에서 빠지고 테스트 수집에 잡힌다.
 */
export const Route = createFileRoute('/event/kurumi')({
  component: EventKurumiLayout,
  notFoundComponent: KurumiNotFound,
})

function EventKurumiLayout() {
  const snackbar = useKurumiSnackbar()
  const isCover =
    useMatch({ from: '/event/kurumi/', shouldThrow: false }) !== undefined

  return (
    // `data-page="landing"` — 셸 본문 영역의 폭 제한·여백을 걷어 화면 바탕이 창 끝까지 칠해지게 한다(랜딩과 같은
    // 신청). 셸이 `/event/` 경로에서 머리줄·바닥줄과 함께 이 여백을 걷게 되면 그쪽 규칙이 앞선다.
    <div
      data-page="landing"
      style={KURUMI_THEME}
      className={`flex min-h-dvh w-full flex-1 flex-col bg-(--ku-bg) text-(--ku-ink) ${BODY_FONT}`}
    >
      <KurumiChipBar hasHomeLink={!isCover} />
      <KurumiNotifyContext value={snackbar.notify}>
        <Outlet />
      </KurumiNotifyContext>
      {/* 설문 공지(#237)가 떠 있는 동안 맨 아래 출처 줄이 공지 위로 올라올 빈자리. */}
      <EventNoticeRoom />
      <Snackbar
        message={snackbar.message}
        onDismiss={snackbar.dismiss}
        barClassName={SNACKBAR_BAR}
      />
    </div>
  )
}

/**
 * 이벤트 안의 없는 주소(지운 `/report`·`/portfolio` 등) — 틀(칩 줄·「처음으로」) 안에 사이트 404와 같은 문구를
 * 그린다. 라우터 기본 「Not Found」 글자 대신이고, 검색에는 싣지 않는다.
 */
function KurumiNotFound() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.notFound.title'), isIndexable: false })

  return (
    <KurumiSection title={t('error.notFound.title')} tone="bg">
      {null}
    </KurumiSection>
  )
}
