import { useTranslation } from 'react-i18next'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useKurumiName } from './kurumi-name'

/**
 * 쿠루미 이벤트 화면의 문서 머리 — 표지는 이벤트 이름(「쿠루미 투자 대작전」), 나머지 화면은 그 앞에 화면 제목을
 * 붙인다(「투자 성향 테스트 · 쿠루미 투자 대작전」). 설명은 화면 모두 이벤트 설명 하나다. 대표 주소는 화면마다
 * 자기 경로이고 친구 결과 쿼리(`?t=`·`?p=`)는 싣지 않는다.
 */
export function useKurumiHead(screenTitle?: string) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const eventTitle = t('event.kurumi.meta.title', { name })
  useDocumentHead({
    title:
      screenTitle === undefined
        ? eventTitle
        : t('event.kurumi.meta.screenTitle', {
            screen: screenTitle,
            event: eventTitle,
          }),
    description: t('event.kurumi.meta.description', { name }),
    isIndexable: true,
  })
}
