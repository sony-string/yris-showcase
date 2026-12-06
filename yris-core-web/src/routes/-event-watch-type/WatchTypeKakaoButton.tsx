import { useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { loadKakaoSdk, sendKakaoFeed } from '@/lib/kakao-share'
import type { WatchType } from './watch-type-data'
import { kakaoFeedOf } from './watch-type-layout'

interface WatchTypeKakaoButtonProps {
  type: WatchType
  /** 공유 아이콘 한 칸의 모양 — 공유 묶음의 다른 아이콘과 같게. */
  itemClass: string
  onSent: () => void
  onFailed: () => void
}

/** 카카오 공식 카카오톡 공유 아이콘 — 카카오 디벨로퍼스 「리소스 다운로드 > 카카오톡」의 원본 그대로(변형 금지). */
const KAKAO_ICON_SRC = '/event/watch-type/icons/kakaotalk-sharing.svg'

/**
 * 카카오톡 공유 버튼 — 키가 있는 빌드에서만 공유 묶음이 그린다(`isKakaoShareEnabled`). 뜰 때 SDK를 미리 불러 두고,
 * 누르면 결과 카드 메시지를 보낸다. SDK를 못 받으면 실패를 알려 링크 복사로 보내게 한다.
 */
export function WatchTypeKakaoButton({
  type,
  itemClass,
  onSent,
  onFailed,
}: WatchTypeKakaoButtonProps) {
  const { t } = useTranslation()

  useEffect(() => {
    void loadKakaoSdk()
  }, [])

  const handleClick = async () => {
    const isSent = await sendKakaoFeed(kakaoFeedOf(type))
    if (isSent) onSent()
    else onFailed()
  }

  return (
    <button
      type="button"
      onClick={() => void handleClick()}
      className={itemClass}
    >
      <img
        src={KAKAO_ICON_SRC}
        alt=""
        width={48}
        height={48}
        draggable={false}
        className="size-12 transition-transform duration-(--duration-fast) group-hover:scale-105 motion-reduce:transition-none"
      />
      {t('event.watchType.share.kakao')}
    </button>
  )
}
