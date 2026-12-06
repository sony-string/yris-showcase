import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { CheckOutlineIcon } from '@/components/CheckOutlineIcon'

/**
 * 접수 완료 — 폼이 있던 자리를 대신한다.
 *
 * **접수 번호를 보여 주지 않는다.** 번호를 주면 그 번호로 진행을 조회할 수 있다고 읽히는데
 * 조회 창구가 없다. 답은 이메일로 간다는 것이 이 화면이 약속하는 전부다.
 *
 * 완료는 종단 상태라 다시 쓰기를 열지 않는다. 페이지는 메인으로 돌려보내고, 모달은 닫기만 남는다.
 */
export function InquiryDone({
  variant,
  onClose,
}: {
  variant: 'page' | 'modal'
  onClose?: () => void
}) {
  const { t } = useTranslation()

  return (
    /* 가운데 정렬이다(시안) — 끝난 화면에는 이어서 읽을 것이 없어 시선을 한 점에 모은다. */
    <div
      role="status"
      className="flex flex-col items-center gap-3 py-6 text-center"
    >
      <CheckOutlineIcon aria-hidden className="text-primary size-10" />
      <p className="text-primary text-base font-bold">
        {t('support.done.title')}
      </p>
      <p className="text-secondary max-w-[22rem] text-sm">
        {t('support.done.body')}
      </p>
      {variant === 'page' ? (
        <Link
          to="/"
          className="border-border text-primary hover:bg-overlay-hover mt-1 rounded-full border px-4 py-2 text-sm"
        >
          {t('support.done.toMain')}
        </Link>
      ) : (
        <Button
          type="button"
          variant="secondary"
          label={t('common.close')}
          onClick={onClose}
        />
      )}
    </div>
  )
}
