import { useTranslation } from 'react-i18next'
import { BrowserIcon, PhoneIcon } from '@/components/CowatchIcons'
import { usePhoneLayout } from '@/hooks/use-phone-layout'
import { ottContext, type OttProvider } from '@/lib/cowatch-ott'

/**
 * 확장을 쓸 수 없는 환경의 채팅 참여 안내 상자 — 방 모달에서 「참여하기」 안내 줄 자리에 둔다
 * (SPEC-FDH-344-chat-web §2). 휴대폰 배치와 PC 배치는 아이콘·문구가 다르다(시안 Entry·PcEntry). 본문은 방 OTT
 * 문장이다(SD-3) — 모르는 OTT면 두 이름 문장.
 */
export function ChatJoinNotice({ provider }: { provider: OttProvider | null }) {
  const { t } = useTranslation()
  const isPhone = usePhoneLayout()
  const Icon = isPhone ? PhoneIcon : BrowserIcon
  const kind = isPhone ? 'mobile' : 'other'

  return (
    <div className="bg-body mt-1 flex gap-3 rounded-[14px] p-4">
      <Icon className="text-primary mt-px size-[22px] shrink-0" />
      <div className="flex flex-col gap-1">
        <p className="text-primary text-[14.5px] font-bold">
          {t(`cowatch.roomModal.chatNotice.${kind}Title`)}
        </p>
        <p className="text-secondary text-[13.5px]">
          {t(`cowatch.roomModal.chatNotice.${kind}Body`, {
            context: ottContext(provider),
          })}
        </p>
      </div>
    </div>
  )
}
