import { useTranslation } from 'react-i18next'
import { currentLanguage, type Language } from '@/lib/i18n'

/**
 * 현재 표시 언어를 **구독하면서** 읽는다.
 *
 * `currentLanguage()`만 부르면 순수 함수라 그 자체로는 재렌더를 유발하지 않는다 — 언어를 바꿔도
 * 이전 언어의 `queryKey`가 그대로 남아 서버 저작 텍스트가 안 바뀐다(D-53 · 케이스 29).
 * `useTranslation()`이 i18next의 언어 변경 이벤트를 구독하는 부분이고, 이 훅은 그 두 줄이
 * 항상 붙어 다니게 묶어 둔 것이다.
 */
export function useLanguage(): Language {
  useTranslation()
  return currentLanguage()
}
