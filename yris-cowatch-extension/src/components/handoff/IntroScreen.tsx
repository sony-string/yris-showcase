import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { HandoffScreen } from '@/components/handoff/HandoffScreen'
import { useRejoinWait } from '@/hooks/use-room-picker'
import { openWebLobby } from '@/lib/handoff/web-lobby'

/** 이용 3단계 문구 키(`panel.intro.step1`…) — 이 차례대로 번호를 붙인다. */
const STEPS = ['step1', 'step2', 'step3'] as const

/**
 * P00 — 보여 줄 방이 없을 때. 마스코트·서비스 소개·3단계·「YRIS에서 방 고르기」(새 탭, LD-5).
 * 시안 Figma FDH-234 `4435:2732`(라이트)·`4435:2754`(다크).
 *
 * 웹 로그아웃으로 회원 → 비회원이 되어 보던 방에서 빠졌으면 제목 아래에 「웹에서 참여를 마치면 이어진다」는
 * 한 줄을 더한다 — 짝은 남아 있어 웹에서 다시 참여하면 이 탭에 이어진다. 반대(비회원 → 회원, 웹 로그인)는
 * 이 화면 대신 `RejoinWaitScreen`이다.
 *
 * 간격은 시안대로 아이콘→제목 16 · 제목→단계 24 · 단계→버튼 24 · 버튼→링크 16이다. 틀의 `gap-4`(16)에
 * 단계 목록의 위아래 `my-2`(8)를 더해 24를 만든다 — 링크 줄을 틀의 마지막 요소로 두려고 묶음을 나누지 않는다.
 */
export function IntroScreen() {
  const { t } = useTranslation()
  const awaitingRejoin = useRejoinWait()?.reason === 'logout'

  return (
    <HandoffScreen code="P00" centered>
      {/* 마스코트는 꾸밈이다 — 화면 이름은 제목이 전한다. 확장 아이콘(`public/icon/`)과 같은 그림. */}
      <img src="/icon/128.png" alt="" className="size-20" />
      <h1 className="text-primary text-center text-lg leading-6 font-bold">
        {t('panel.intro.title')}
      </h1>
      {awaitingRejoin && (
        <p
          role="status"
          className="text-secondary text-center text-sm leading-5 font-medium"
        >
          {t('panel.intro.rejoin')}
        </p>
      )}
      <ol className="my-2 flex w-full flex-col gap-2">
        {STEPS.map((step, index) => (
          <li
            key={step}
            className="bg-body flex items-center gap-3 rounded-md px-4 py-3"
          >
            {/* 번호는 목록 차례와 겹쳐 읽히지 않게 숨긴다. 바탕은 `color/accent` 12%. */}
            <span
              aria-hidden="true"
              className="bg-accent-bg/12 text-accent flex size-6 shrink-0 items-center justify-center rounded-full text-sm leading-4 font-bold"
            >
              {index + 1}
            </span>
            <span className="text-primary min-w-0 flex-1 text-base leading-5 font-medium">
              {t(`panel.intro.${step}`)}
            </span>
          </li>
        ))}
      </ol>
      <Button
        label={t('panel.intro.cta')}
        variant="primary"
        width="100%"
        onClick={openWebLobby}
      />
    </HandoffScreen>
  )
}
