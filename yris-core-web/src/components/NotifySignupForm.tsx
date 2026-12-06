import { useState } from 'react'
import type { FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { CheckCircleIcon } from '@/components/CheckCircleIcon'
import { useNotifySignupMutation } from '@/api/notify-signup'
import { notifySignupRequestSchema } from '@/schemas/notify-signup'

/**
 * 알림 신청 CTA 폼 (SPEC-FDH-26-cowatch-teaser §3 · Figma `ComingSoonBanner` 폼 정합 2026-07-28).
 *
 * 배너·`/cowatch` 페이지 2곳이 쓰므로 `components/` 공용이다(두 번째 사용처 규칙). 표현 정본 =
 * Figma `coming-soon-form`(입력 flex-1 + 제출 버튼 한 줄 · 폭 540 · h52 · radius 12). 입력이
 * Astryx `TextInput`이 아니라 네이티브인 이유는 셸 검색창과 같다 — 시안 규격(h52)이 Astryx 입력
 * 사이즈 스케일 밖이라 겉모양은 시안을 따르고 시맨틱만 지킨다(Header의 `<input type="search">` 선례).
 *
 * **상태는 폼 로컬이다 — 라우터 pending이 아니다**: `idle → submitting → success | error`.
 * Zod 검증 실패는 상태 전이가 아니라 idle 유지 + 안내다(요청 전 차단 — 케이스 19). 그래서
 * 검증 실패 표시가 mutation 상태가 아니라 별도 로컬 상태다.
 */
export function NotifySignupForm() {
  const { t } = useTranslation()
  const [email, setEmail] = useState('')
  const [isInvalid, setIsInvalid] = useState(false)
  const mutation = useNotifySignupMutation()

  // success는 종단 상태다(상태 머신 `success → [*]`) — 폼을 안내문으로 교체하고 재입력을 열지
  // 않는다(시안 Submitted: 체크 아이콘 + 안내 문구). 재신청은 멱등이라 막을 이유도, 권할 이유도 없다.
  if (mutation.isSuccess) {
    return (
      <p
        role="status"
        className="text-secondary flex items-center justify-center gap-2 text-sm"
      >
        <CheckCircleIcon aria-hidden className="size-5 shrink-0" />
        {t('notify.form.success')}
      </p>
    )
  }

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    const parsed = notifySignupRequestSchema.safeParse({ email })
    if (!parsed.success) {
      setIsInvalid(true)
      return
    }
    setIsInvalid(false)
    mutation.mutate(parsed.data.email)
  }

  return (
    // noValidate — 검증 게이트는 Zod 하나다. 브라우저 내장 email 검증이 먼저 물면 안내 문구가
    // 브라우저·언어마다 갈려 케이스 19(스키마 검증 안내)가 검증 불가능해진다.
    <form
      onSubmit={handleSubmit}
      noValidate
      className="flex w-full max-w-[540px] flex-col gap-2"
      aria-label={t('notify.form.regionLabel')}
    >
      {/* 모바일은 세로 스택(입력 위·버튼 풀폭 아래 — 시안 375 변형), sm+는 한 줄이다. */}
      <div className="flex w-full flex-col gap-2 sm:flex-row">
        {/* h-13(52)·radius 12·테두리 강조는 시안 email-input 규격이다. min-w-0이 없으면 좁은
            뷰포트에서 placeholder 고유 폭이 flex 축소를 막아 버튼이 밀려난다. */}
        <input
          type="email"
          aria-label={t('notify.form.emailLabel')}
          placeholder={t('notify.form.emailPlaceholder')}
          value={email}
          onChange={(event) => {
            setEmail(event.target.value)
            // 수정을 시작하면 이전 검증 안내를 걷는다 — 고친 뒤에도 남아 있는 경고는 거짓말이다.
            setIsInvalid(false)
          }}
          className="border-border-strong bg-body text-primary placeholder:text-secondary h-13 min-w-0 flex-1 rounded-xl border px-4 text-[17px]"
        />
        {/* submitting 동안 disabled — 연타가 멱등이라 서버는 안전하지만, 진행 중 표시가 없으면
            사용자가 실패로 오인해 연타한다. isLoading이 진행 표시와 차단을 함께 진다(시안 Loading).
            색은 primary 변형 소유라 덮지 않는다 — 덮는 것은 시안 규격(h52·radius 12)이 Astryx
            사이즈 스케일 밖인 치수뿐이다(입력과 같은 근거). */}
        <Button
          type="submit"
          variant="primary"
          label={t('notify.form.submit')}
          isLoading={mutation.isPending}
          isDisabled={mutation.isPending}
          className="h-13 rounded-xl px-5 text-[17px] sm:shrink-0"
        />
      </div>

      {isInvalid && (
        <p className="text-error text-sm">{t('notify.form.invalidEmail')}</p>
      )}

      {mutation.isError && (
        <p role="alert" className="text-error text-sm">
          {t('notify.form.error')}
        </p>
      )}
    </form>
  )
}
