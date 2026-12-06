import { useTranslation } from 'react-i18next'
import type { Language } from '@/lib/i18n'
import { useSyncViewStore } from '@/sync/engine/sync-view-store'
import type { Translate } from '@/sync/bar/bar-model'

/**
 * 패널 언어와 좁은 `t`. 언어가 바뀌면 다시 그린다(다시 마운트하지 않음, FDH-234 SD-16).
 *
 * 싱크 바의 모든 `t` 호출에 방 OTT 이름 `ott`(`ott.name.<provider>`, 지금 방 `view.provider`)를 더한다
 * (SPEC-FDH-409-extension §2.11 · §3.9). OTT 이름 뒤는 「에서」와 명사뿐이라 OTT마다 문장을 나누지 않는다.
 * 화면 모델이 없으면 넷플릭스 — 넷플릭스 방 문장은 지금과 같은 글자다.
 */
export function useBarTranslate(): { t: Translate; language: Language } {
  const { t, i18n } = useTranslation()
  const provider = useSyncViewStore(
    (state) => state.view?.provider ?? 'NETFLIX',
  )
  const language: Language = i18n.language === 'ko' ? 'ko' : 'en'
  const ott = t(`ott.name.${provider}`)
  return { t: (key, values) => t(key, { ott, ...values }), language }
}
