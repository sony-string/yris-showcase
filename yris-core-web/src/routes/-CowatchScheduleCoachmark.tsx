import { useTranslation } from 'react-i18next'
import {
  CoachmarkBubble,
  CoachmarkRing,
  CoachmarkTail,
} from '@/components/Coachmark'

/**
 * 「편성표」 버튼 둘레 강조(Figma `180.B1` 5591:12096) — 버튼 2px 바깥에 보라 링 2px를 두르고, 그 바깥으로 옅은 보라
 * 두 겹이 로비에 들어올 때 세 번 번졌다 사라진다(`CoachmarkRing`). 움직임 줄이기면 번짐 없이 링만 남는다.
 * 말풍선 꼬리도 여기 둔다 — 꼬리 가운데가 버튼 가운데에 오도록 버튼 기준으로 놓는다.
 *
 * 버튼을 감싼 `relative` 상자 안에 그린다. 전부 장식이라 화면 읽기에서 빠지고 누름을 가로채지 않는다.
 */
export function ScheduleCoachmarkHighlight() {
  return (
    <>
      <CoachmarkRing className="-inset-1 rounded-[14px]" />
      {/* 꼬리(Figma `tail` 16×8) — 버튼 아래 14px에서 위를 가리킨다. */}
      <CoachmarkTail
        direction="up"
        className="top-full left-1/2 z-10 mt-3.5 -translate-x-1/2"
      />
    </>
  )
}

interface ScheduleCoachmarkProps {
  /** 「편성표」 버튼이 설명으로 읽을 두 줄의 id — 버튼의 `aria-describedby`와 짝이다. */
  titleId: string
  hintId: string
  onDismiss: () => void
}

/**
 * 편성표 안내 말풍선(Figma `180/Coachmark` 꼬리=위, core-web #180) — 보라 면에 흰 두 줄과 닫기 버튼. 버튼 줄 오른쪽
 * 끝에 오른쪽을 맞춰 「편성표」 버튼 아래에 뜬다(꼬리는 `ScheduleCoachmarkHighlight`가 그린다). 글은 264px에서
 * 줄을 바꾸고, 좁은 화면에서는 화면 폭 안으로 줄어든다.
 *
 * 초점을 가져가지 않는다 — 두 줄은 「편성표」 버튼의 설명으로 읽힌다. 아래 검색 줄 위에 얹히므로 쌓임 순서를 올린다.
 */
export function ScheduleCoachmark({
  titleId,
  hintId,
  onDismiss,
}: ScheduleCoachmarkProps) {
  const { t } = useTranslation()

  return (
    <CoachmarkBubble
      titleId={titleId}
      hintId={hintId}
      title={t('cowatch.schedule.coachmark.title')}
      hint={t('cowatch.schedule.coachmark.hint')}
      closeLabel={t('cowatch.schedule.coachmark.close')}
      onDismiss={onDismiss}
      className="absolute top-full right-0 z-10 mt-5.5 max-w-[calc(100vw-2rem)]"
    />
  )
}
