import { createFileRoute } from '@tanstack/react-router'
import { PolicyDocument } from '@/components/PolicyDocument'
import { useDocumentHead } from '@/hooks/use-document-head'
import { useTranslation } from 'react-i18next'

/** 이용약관 (SPEC-FDH-28-auth-fe §3.1 · US-7.1). 비인증 — 동의 전 열람이 성립해야 한다. */
export const Route = createFileRoute('/policies/terms')({
  component: TermsPage,
})

function TermsPage() {
  const { t } = useTranslation()
  useDocumentHead({ title: t('meta.terms.title'), isIndexable: true })
  return <PolicyDocument slug="terms" />
}
