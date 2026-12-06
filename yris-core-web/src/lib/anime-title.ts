import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import type { Language } from '@/lib/i18n'
import type { AnimeTitle } from '@/schemas/cowatch'

/**
 * 같이보기 작품명 선택 — 로비 카드·메인 블록·작품 후보가 모두 이 모듈 하나로 고른다.
 *
 * 서버는 작품명을 두 언어로 함께 보내고 고르기를 화면에 맡긴다. 화면마다 언어를 따로 고르면 같은
 * 작품이 카드와 후보에서 다른 이름으로 보인다.
 */

/**
 * 표시 언어 값 → 다른 언어 값 → null. 빈 문자열은 없는 값으로 본다.
 *
 * @return 두 언어가 모두 비었으면 null — 화면이 「작품 정보 없음」을 그린다
 */
export function pickAnimeTitle(
  title: AnimeTitle,
  language: Language,
): string | null {
  const other: Language = language === 'ko' ? 'en' : 'ko'
  return title[language] || title[other] || null
}

/** 제목 하나를 그리는 곳(카드)용 — 표시 언어가 바뀌면 다시 고른다. */
export function useAnimeTitle(title: AnimeTitle): string {
  return useAnimeTitlePicker()(title)
}

/**
 * 목록(작품 후보 라벨 등)용 — 훅은 반복문 안에서 부를 수 없으므로 고르는 함수를 돌려주고 map 안에서
 * 쓴다. 표시 언어 변경을 구독한다.
 */
export function useAnimeTitlePicker(): (title: AnimeTitle) => string {
  const { t } = useTranslation()
  const language = useLanguage()
  return (title) =>
    pickAnimeTitle(title, language) ?? t('cowatch.room.animeUnknown')
}
