import { useTranslation } from 'react-i18next'
import type { CopyLinkResult } from './use-copy-room-link'

/**
 * 「방 링크 복사」 결과 안내 — 입력 영역 바로 위, 채팅 목록 위에 띄운다(확장 채팅 머리줄의 안내와 같은 모양·문구).
 * 성공이면 「방 링크를 복사했어요」(비번방이면 비밀번호는 따로 알리라는 둘째 줄), 실패면 「복사하지 못했어요」다.
 */
export function CopyLinkNotice({
  result,
  isPrivate,
}: {
  result: CopyLinkResult
  isPrivate: boolean
}) {
  const { t } = useTranslation()

  return (
    <div className="relative">
      <div className="pointer-events-none absolute inset-x-4 bottom-full z-30 mb-2 flex justify-center">
        <p
          role="status"
          className="bg-elevated border-border flex max-w-full flex-col items-center rounded-[14px] border px-3.5 py-2 text-center text-[13.5px] leading-[1.5] font-medium shadow-[0_1px_0_rgba(0,0,0,0.04),0_10px_15px_rgba(0,0,0,0.08)]"
        >
          {result === 'copied' ? (
            <>
              <span className="text-primary">
                {t('panel.chat.shareLink.copied')}
              </span>
              {isPrivate && (
                <span className="text-secondary text-[12px] leading-[18px]">
                  {t('panel.chat.shareLink.password')}
                </span>
              )}
            </>
          ) : (
            <span className="text-brand-coral">
              {t('panel.chat.shareLink.failed')}
            </span>
          )}
        </p>
      </div>
    </div>
  )
}
