import { useTranslation } from 'react-i18next'

/**
 * 이벤트의 주인공 이름 — locales `event.kurumi.name` 한 곳에만 있다. 제목·설명 문구는 모두
 * `{{name}}`으로 받아서, 작품명으로 바꿀 때 언어마다 한 줄만 고치면 된다.
 *
 * 문구는 이름 뒤에 조사를 붙이지 않는다(받침에 따라 갈리는 「와/과」 등) — 이름이 바뀌어도 문장이 맞게.
 */
export function useKurumiName(): string {
  const { t } = useTranslation()
  return t('event.kurumi.name')
}
