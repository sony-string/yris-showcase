import { useEffect, useId, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { PolicyLinks } from '@/components/PolicyLinks'
import { promptCowatchLogin } from '@/hooks/use-room-join'
import { track } from '@/lib/analytics'
import { startGuestSession } from '@/lib/api-client'
import { RoomModalFrame } from './CowatchModalFrame'
import { IdCardIcon } from './handoff/HandoffIcons'
import { ModalBanner } from './ModalBanner'

/** 폭을 꽉 채운 버튼 — 높이 48. 비활성은 시안 버튼 규칙대로 불투명도 40%다(Astryx 기본은 50%). */
const BUTTON = 'h-12 rounded-md px-4 text-base font-bold disabled:opacity-40'

interface RoomAgeQuestionProps {
  /** 로그인 뒤 돌아올 방 주소(채팅으로만 참여하던 것이면 그 표시 포함). */
  returnTo: string
  /** 비회원 토큰을 받았다 — 방 모달이 방을 읽고 참여를 잇는다. */
  onGuestReady: () => void
  onClose: () => void
}

/**
 * 방 모달의 나이 질문 — 회원도 비회원도 아닌(비회원 쿠키가 없는) 사람이 방에 들어오려 할 때 로그인 창 대신
 * 뜬다. 연령 확인 창의 흔한 틀(아이콘·가운데 정렬 질문·폭을 채운 버튼 둘)이다. 위 버튼 「네, 만 14세
 * 이상이에요」가 곧 나이 확인이라 비회원 토큰을 받고, 방 모달이 참여를 잇는다. 아래 「아니요, 만 14세 미만이에요」는
 * 같은 틀로 참여할 수 없다는 안내와 「목록으로」를 보인다(기억하지 않는다 — 다시 들어오면 다시 묻는다). 맨 아래
 * 「이미 회원이에요? 로그인」은 로그인 창을 이 창 위에 띄우고 로그인 뒤 이 방으로 돌아온다.
 */
export function RoomAgeQuestion({
  returnTo,
  onGuestReady,
  onClose,
}: RoomAgeQuestionProps) {
  const { t } = useTranslation()
  const titleId = useId()
  const [isUnderage, setIsUnderage] = useState(false)
  const [isPending, setIsPending] = useState(false)
  const [isFailed, setIsFailed] = useState(false)
  const toListRef = useRef<HTMLButtonElement>(null)
  const isShownTracked = useRef(false)

  // 방문 분석 — 질문이 뜬 수가 참여 직전 단계의 분모다. 개발 모드의 효과 두 번 실행에도 한 번만 센다.
  useEffect(() => {
    if (isShownTracked.current) return
    isShownTracked.current = true
    track('cowatch_age_gate', { result_status: 'shown' })
  }, [])

  // 「아니요」 버튼이 사라지며 포커스를 잃는다 — 남은 동작(「목록으로」)으로 옮긴다.
  useEffect(() => {
    if (isUnderage) toListRef.current?.focus()
  }, [isUnderage])

  async function handleConfirm() {
    if (isPending) return
    setIsPending(true)
    setIsFailed(false)
    const outcome = await startGuestSession()
    setIsPending(false)
    if (outcome === 'issued') {
      track('cowatch_age_gate', { result_status: 'confirm' })
      onGuestReady()
      return
    }
    track('cowatch_age_gate', { result_status: 'fail' })
    setIsFailed(true)
  }

  function handleUnderage() {
    track('cowatch_age_gate', { result_status: 'underage' })
    setIsUnderage(true)
  }

  function handleMemberLogin() {
    track('cowatch_age_gate', { result_status: 'member_login' })
    promptCowatchLogin(returnTo, 'cowatch_age_gate')
  }

  if (isUnderage) {
    return (
      <RoomModalFrame labelledBy={titleId} gapClass="gap-6" onClose={onClose}>
        <AgeQuestionHead
          titleId={titleId}
          title={t('cowatch.guest.age.underageTitle')}
          description={t('cowatch.guest.age.underageDescription')}
        />
        <Button
          ref={toListRef}
          type="button"
          variant="primary"
          width="100%"
          label={t('cowatch.roomModal.toList')}
          className={BUTTON}
          onClick={onClose}
        />
      </RoomModalFrame>
    )
  }

  return (
    <RoomModalFrame labelledBy={titleId} gapClass="gap-6" onClose={onClose}>
      <AgeQuestionHead
        titleId={titleId}
        title={t('cowatch.guest.age.title')}
        description={t('cowatch.guest.age.description')}
      />
      {isFailed && <ModalBanner message={t('cowatch.error.retryLater')} />}
      <div className="flex flex-col gap-2">
        <Button
          type="button"
          variant="primary"
          width="100%"
          label={t('cowatch.guest.age.confirm')}
          className={BUTTON}
          isLoading={isPending}
          isDisabled={isPending}
          onClick={() => void handleConfirm()}
        />
        {/* 중립 회색 바탕 — 주 버튼과 같은 무게로 보이지 않게 Astryx 보조 변형 그대로 둔다. */}
        <Button
          type="button"
          variant="secondary"
          width="100%"
          label={t('cowatch.guest.age.under')}
          className={BUTTON}
          isDisabled={isPending}
          onClick={handleUnderage}
        />
      </div>
      <div className="flex flex-col items-center gap-1">
        <PolicyLinks />
        <button
          type="button"
          className="text-secondary hover:text-primary min-h-11 text-[13px] underline underline-offset-4"
          onClick={handleMemberLogin}
        >
          {t('cowatch.guest.age.memberLogin')}
        </button>
      </div>
    </RoomModalFrame>
  )
}

/**
 * 머리 — 브랜드 보라 신분증 아이콘(지름 64 원, 설치 안내 아이콘 원과 같은 크기), 가운데 정렬 질문·설명. 창이
 * 열리면 버튼이 아니라 제목에 포커스를 둔다 — 어느 답도 미리 골라 두지 않아 Enter로 잘못 답하지 않고, 화면
 * 읽기는 질문부터 읽는다.
 */
function AgeQuestionHead({
  titleId,
  title,
  description,
}: {
  titleId: string
  title: string
  description: string
}) {
  return (
    <div className="flex flex-col items-center gap-4 text-center">
      <span
        aria-hidden
        className="bg-brand-violet/15 text-brand-violet flex size-16 items-center justify-center rounded-full"
      >
        <IdCardIcon className="size-8" />
      </span>
      <div className="flex flex-col gap-2">
        <h2
          id={titleId}
          tabIndex={-1}
          data-autofocus
          className="text-primary font-heading text-2xl font-bold text-balance break-keep outline-none"
        >
          {title}
        </h2>
        <p className="text-primary text-[15px] text-balance break-keep">
          {description}
        </p>
      </div>
    </div>
  )
}
