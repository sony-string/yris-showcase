import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { HexFrame } from './HexFrame'
import { BODY_FONT, CARD, DISPLAY_FONT } from './sc-theme'
import type { Heroine } from './quiz-data'

interface FriendResultCardProps {
  heroine: Heroine
}

/**
 * 친구의 결과 — 공유 주소(`?t=<히로인>`)로 들어온 사람에게 시작 화면에서 보인다. 친구가 받은 히로인의 육각형
 * 그림·이름·직책과 「나도 해 보기」로 이끄는 한 줄. 반전 문구가 있는 후보(오토리 탄)면 「(참고: 남자입니다)」를
 * 이름 아래에 덧붙인다. 휴대폰에서는 키 비주얼 자리에 놓여 「나도 해 보기」가 첫 화면 안에 남는다.
 */
export function FriendResultCard({ heroine }: FriendResultCardProps) {
  const { t } = useTranslation()
  const headingId = useId()
  const name = t(heroine.nameKey)

  return (
    <section
      aria-labelledby={headingId}
      className={`flex items-center gap-4 px-4.5 py-4 shadow-[6px_6px_0_var(--sc-teal)] lg:px-6 lg:py-5 ${CARD}`}
    >
      <HexFrame heroine={heroine} size="friend" isEager />
      <div className={`flex min-w-0 flex-col gap-1.5 ${BODY_FONT}`}>
        <h2
          id={headingId}
          className="m-0 text-[14px] leading-[1.4] font-black text-(--sc-pink)"
        >
          {t('event.studentCouncil.friend.heading')}
        </h2>
        <p
          className={`m-0 text-[22px] leading-[1.25] break-keep lg:text-[26px] ${DISPLAY_FONT}`}
        >
          {t('event.studentCouncil.friend.result', { name })}
        </p>
        {heroine.twist !== undefined && (
          <p className="m-0 text-[14px] leading-[1.4] font-black break-keep">
            {t(heroine.twist.noteKey)}
          </p>
        )}
        <p className="m-0 text-[14px] leading-[1.4] font-medium break-keep">
          {t(heroine.roleKey)} · {t('event.studentCouncil.friend.note')}
        </p>
      </div>
    </section>
  )
}
