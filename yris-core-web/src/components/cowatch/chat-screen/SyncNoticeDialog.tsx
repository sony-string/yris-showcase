import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Dialog } from '@astryxdesign/core/Dialog'
import { Icon } from '@astryxdesign/core/Icon'
import { IconButton } from '@astryxdesign/core/IconButton'

/**
 * 영상 동기화 안내(SPEC-FDH-344-chat-web §2 「채팅 화면에 들어오기」) — 채팅 화면이 연결하기 전에 띄운다.
 * 「확인」은 닫고 연결하게 하고, 왼쪽 위 뒤로(「<」)·Esc·모달 밖 누르기는 모두 뒤로로 보고 연결하지 않고 같이보기
 * 목록으로 보낸다(Esc·바깥 누르기는 `onOpenChange`로 온다). 배치는 `SyncModal`을 따른다(폭 400, 전폭 버튼).
 */
export function SyncNoticeDialog({
  onConfirm,
  onBack,
}: {
  onConfirm: () => void
  onBack: () => void
}) {
  const { t } = useTranslation()
  const titleId = useId()

  return (
    <Dialog
      isOpen
      aria-labelledby={titleId}
      // 여백은 안쪽 상자가 갖는다 — 뒤로 버튼을 모달 모서리 기준으로 둔다(Dialog 기본 여백 16 + 32 = 48).
      padding={0}
      width={400}
      maxHeight="calc(100dvh - 3rem)"
      className="overscroll-none"
      onOpenChange={(isOpen) => {
        if (!isOpen) onBack()
      }}
    >
      <div className="relative flex flex-col gap-6 overflow-y-auto overscroll-none p-12">
        <header className="flex flex-col items-center gap-3 text-center">
          <h2
            id={titleId}
            className="font-heading text-primary text-xl leading-snug font-bold"
          >
            {t('cowatch.chat.syncNotice.title')}
          </h2>
          <p className="text-secondary text-sm">
            {t('cowatch.chat.syncNotice.body')}
          </p>
        </header>
        <Button
          variant="primary"
          type="button"
          width="100%"
          label={t('cowatch.chat.syncNotice.ok')}
          onClick={onConfirm}
        />
        {/*
          뒤로 — 왼쪽 위 구석. 바탕은 모달과 같게(ghost) 두고 얇고 연한 윤곽선으로 버튼임을 보인다. 윤곽선은
          `border`가 아니라 안쪽 그림자다 — 크롬은 1px보다 얇은 `border`를 1px로 그린다. 보이는 크기는 작게(28px)
          두고, 누르는 곳만 투명한 `::after`로 채팅 화면 버튼과 같은 44px 넘게 넓힌다. 맨 뒤에 두는 이유는
          `SyncModal`의 닫기 칩과 같다 — 앞에 두면 열자마자 이 버튼에 포커스가 잡힌다.
        */}
        <span className="absolute top-3 left-3">
          <IconButton
            label={t('panel.toLobby')}
            variant="ghost"
            size="sm"
            className="inset-ring-border-strong/60 relative inset-ring-[0.5px] after:absolute after:-inset-2.5"
            icon={<Icon icon="chevronLeft" size="sm" />}
            onClick={onBack}
          />
        </span>
      </div>
    </Dialog>
  )
}
