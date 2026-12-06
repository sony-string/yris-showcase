import { createFileRoute } from '@tanstack/react-router'
import { PolicyDocument } from '@/components/PolicyDocument'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useTranslation } from 'react-i18next'

/**
 * 개인정보처리방침 (SPEC-FDH-28-auth-fe §3.1 · US-7.1). FDH-26이 세워 둔 STUB를 회수했다.
 *
 * **비인증 라우트**다 — 동의하기 전에 읽을 수 있어야 동의가 실질을 갖는다. 본문은 서버가
 * 저작·서빙하므로(D-43) 이 파일에는 문서 내용이 없다.
 *
 * 로더 프리페치를 걸지 않는다: 표시 언어가 조회 키에 들어가는데 로더는 i18next 구독 밖이라
 * 언어 전환 직후 첫 진입에서 이전 언어를 프리페치할 수 있다.
 */
export const Route = createFileRoute('/policies/privacy-policy')({
  component: PrivacyPolicyPage,
})

function PrivacyPolicyPage() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.privacy.title'), isIndexable: true })
  return <PolicyDocument slug="privacy-policy" />
}
