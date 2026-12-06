import { useTranslation } from 'react-i18next'
import { currentLanguage, setLanguage, type Language } from '@/lib/i18n'

/**
 * 패널 언어를 구독하면서 읽는다(SPEC-FDH-234-ext-shell §3.3). `useTranslation()`이 i18next의
 * 언어 변경 이벤트를 구독하는 부분이다.
 */
export function useLanguage(): {
  language: Language
  setLanguage(language: Language): Promise<void>
} {
  useTranslation()
  return { language: currentLanguage(), setLanguage }
}
