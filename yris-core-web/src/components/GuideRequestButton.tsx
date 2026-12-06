import type { SVGProps } from 'react'
import { useTranslation } from 'react-i18next'

interface GuideRequestButtonProps {
  isRequested: boolean
  /** 로그인 판정·요청 상태를 아직 모른다 — 누를 수 없다. */
  disabled: boolean
  /** 이 작품 요청이 오가는 중 — 초점을 잃지 않게 `disabled` 대신 누름만 막는다. */
  isBusy: boolean
  onToggle: () => void
}

/**
 * 가이드 준비 중 작품의 「가이드 요청」 토글. 요청 전에는 「가이드 보기」와 같은 테두리 버튼이고,
 * 요청하면 강조색으로 채운 「요청함」이 된다. 다시 누르면 취소다.
 */
export function GuideRequestButton({
  isRequested,
  disabled,
  isBusy,
  onToggle,
}: GuideRequestButtonProps) {
  const { t } = useTranslation()
  const tone = isRequested
    ? 'border-accent-bg bg-accent-bg text-on-accent'
    : 'border-border text-primary hover:bg-overlay-hover'

  function handleClick() {
    if (isBusy) return
    onToggle()
  }

  return (
    <button
      type="button"
      aria-pressed={isRequested}
      aria-disabled={isBusy || undefined}
      disabled={disabled}
      onClick={handleClick}
      className={`inline-flex items-center gap-1.5 rounded-full border px-3 py-1.5 text-sm disabled:opacity-50 aria-disabled:opacity-50 ${tone}`}
    >
      {isRequested ? (
        <>
          {t('anime.card.requested')}
          <CheckIcon aria-hidden className="size-3.5" />
        </>
      ) : (
        <>
          <PlusIcon aria-hidden className="size-3.5" />
          {t('anime.card.requestGuide')}
        </>
      )}
    </button>
  )
}

export function PlusIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg viewBox="0 0 16 16" fill="none" {...props}>
      <path
        d="M8 3v10M3 8h10"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
      />
    </svg>
  )
}

export function CheckIcon(props: SVGProps<SVGSVGElement>) {
  return (
    <svg viewBox="0 0 16 16" fill="none" {...props}>
      <path
        d="m3 8.5 3.2 3.2L13 4.8"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}
