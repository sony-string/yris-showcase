import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Dialog } from '@astryxdesign/core/Dialog'

/**
 * 탈퇴 확인 (SPEC-FDH-28-auth-fe §3.2 · 케이스 24·25). Figma `WithdrawConfirmModal`(`201:42`)
 * 정합 — 중앙 정렬 제목·본문에 취소/탈퇴하기 2버튼이 나란히 선다.
 *
 * **'탈퇴하기'를 누른 경우에만** `DELETE /auth/me`가 나간다(US-6.1) — 메뉴 항목 클릭만으로
 * 요청이 나가면 복구 불가능한 삭제가 오조작 한 번에 일어난다.
 *
 * `purpose="required"`라 Astryx가 `alertdialog` 역할을 주고 배경 클릭·Esc를 막는다 —
 * 되돌릴 수 없는 결정을 흘려보내지 않기 위한 것이다.
 */

interface WithdrawConfirmModalProps {
  isPending: boolean
  onCancel: () => void
  onConfirm: () => void
}

export function WithdrawConfirmModal({
  isPending,
  onCancel,
  onConfirm,
}: WithdrawConfirmModalProps) {
  const { t } = useTranslation()
  const titleId = useId()

  return (
    <Dialog
      isOpen
      aria-labelledby={titleId}
      purpose="required"
      width={400}
      // 기본 `75vh`는 창이 짧을 때 남는 공간을 두고 스크롤을 만든다 — AuthModal과 같은 이유.
      maxHeight="calc(100dvh - 3rem)"
      // `<dialog>` 자신이 스크롤 컨테이너다(`overflow-y: auto`). Astryx가 거는
      // `overscroll-behavior: contain`은 **부모로의 전파만** 막고 자기 안에서의 고무줄 바운스는
      // 남겨서, 스크롤할 내용이 없어도 당기면 살짝 밀렸다 제자리로 돌아온다(실측 2026-07-27 —
      // `scrollHeight === clientHeight`인데도 튕겼다). `none`이라야 그 바운스까지 없어지고,
      // 내용이 진짜 넘칠 때의 스크롤은 그대로 동작한다.
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        if (!isOpen) onCancel()
      }}
    >
      {/* 스크롤·바운스 처리는 AuthModal과 같다 — 그쪽 주석이 이유를 적고 있다. */}
      <div className="flex flex-col gap-6 overflow-y-auto overscroll-none px-8 pt-8 pb-8">
        <div className="flex flex-col items-center gap-3">
          <h2
            id={titleId}
            className="font-heading text-primary text-center text-xl font-bold"
          >
            {t('account.withdraw.title')}
          </h2>
          {/* 삭제 대상 고지는 두 줄이 한 문단이다 — 줄바꿈을 살려야 시안의 리듬이 나온다. */}
          <p className="text-secondary text-center text-sm whitespace-pre-line">
            {t('account.withdraw.body')}
          </p>
        </div>

        {/* 두 버튼의 폭을 같게 둔다(시안) — 위험한 쪽만 넓히면 그쪽으로 눈이 끌린다. */}
        <div className="flex gap-3">
          <Button
            variant="secondary"
            type="button"
            width="100%"
            label={t('common.cancel')}
            onClick={onCancel}
          />
          <Button
            variant="destructive"
            type="button"
            width="100%"
            label={t('account.withdraw.confirm')}
            isLoading={isPending}
            onClick={onConfirm}
          />
        </div>
      </div>
    </Dialog>
  )
}
