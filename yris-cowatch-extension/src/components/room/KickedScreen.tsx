import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { PolicyLinks } from '@/components/PolicyLinks'
import { PRIMARY_BUTTON } from '@/components/room/buttons'
import { openLobby } from '@/lib/room/panel-ui'

/**
 * P29 강퇴 안내(SPEC-FDH-234-ext-room §3.5 · SD-20 · Figma FDH-234 P29) — 보이는 방에서 내보내지면 패널
 * 본문 전체를 바꾼다. 「같이보기 목록으로」를 눌러도 이 화면은 그대로다(보이는 방이 바뀌거나 패널을 다시 열 때까지).
 * 맨 끝에 다른 방 밖 화면(`HandoffScreen`)과 같은 이용약관 · 개인정보처리방침 링크 줄을 둔다.
 */
export function KickedScreen() {
  const { t } = useTranslation()
  const titleId = useId()

  return (
    <section
      aria-labelledby={titleId}
      className="bg-surface flex h-full flex-col items-center justify-center gap-3 px-8 text-center"
    >
      <h2
        id={titleId}
        className="text-primary text-[17px] leading-[20px] font-bold"
      >
        {t('panel.kicked.title')}
      </h2>
      <p className="text-secondary text-[13px] leading-[16px] font-medium">
        {t('panel.kicked.body')}
      </p>
      <button
        type="button"
        onClick={openLobby}
        className={`${PRIMARY_BUTTON} mt-4`}
      >
        {t('panel.toLobby')}
      </button>
      <PolicyLinks />
    </section>
  )
}
