import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Heading } from '@astryxdesign/core/Heading'
import { Text } from '@astryxdesign/core/Text'
import { policyDocumentQueryOptions } from '@/api/policies'
import { InlineFailure } from '@/components/InlineFailure'
import { isApiError } from '@/lib/api-client'
import { POLICY_NAME_KEYS } from '@/lib/policies'
import { useLanguage } from '@/hooks/use-language'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import type { PolicySlug } from '@/schemas/policies'

/**
 * 정책 문서 본문 (SPEC-FDH-28-auth-fe §2 정책 문서 페이지 · 케이스 26·28·29·30).
 *
 * **본문은 서버 저작 텍스트**라 i18n 번들에 없다(D-43) — 조회 키에 표시 언어를 실어 받는다.
 * 페이지 제목만 번들 값이다(푸터·동의 모달 링크와 같은 키를 공유 — §9).
 *
 * `useSuspenseQuery`가 아니라 `useQuery`인 것이 의도다: 언어를 바꾸면 키가 갈리고 새 키의 데이터가
 * 아직 없으므로 **본문 영역이 즉시 로딩으로 떨어져야** 한다(SC-7 · 케이스 29). Suspense로 올리면
 * 라우터 레벨 pending이 페이지 전체를 대체해 "이전 언어 본문이 남지 않는다"의 관측 지점이 사라진다.
 */

interface PolicyDocumentProps {
  slug: PolicySlug
}

export function PolicyDocument({ slug }: PolicyDocumentProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const { data, error, isPending, refetch } = useQuery(
    policyDocumentQueryOptions(slug, language),
  )

  return (
    <section className="flex flex-col gap-4">
      <Heading level={1}>{t(POLICY_NAME_KEYS[slug])}</Heading>
      <PolicyBody
        isPending={isPending}
        error={error}
        document={data}
        onRetry={() => void refetch()}
      />
    </section>
  )
}

interface PolicyBodyProps {
  isPending: boolean
  error: unknown
  document?: { version: number; publishedAt: string; body: string }
  onRetry: () => void
}

function PolicyBody({ isPending, error, document, onRetry }: PolicyBodyProps) {
  const { t } = useTranslation()
  const language = useLanguage()

  if (isPending) {
    return (
      <Text size="sm" color="secondary">
        {t('common.loading')}
      </Text>
    )
  }

  if (error) {
    // 404는 "그 문서가 없다"이고 나머지는 "지금 못 가져왔다"다 — 재시도 제공 여부가 갈린다.
    const isNotFound =
      isApiError(error) && error.type === ERROR_TYPES.policyNotFound
    return isNotFound ? (
      <Text color="secondary">{t('policy.notFound')}</Text>
    ) : (
      <InlineFailure
        message={t('common.error.temporary')}
        retryLabel={t('common.retry')}
        onRetry={onRetry}
      />
    )
  }

  if (!document) return null

  return (
    <>
      {/* 버전·발행일은 값 자체가 정보라 레이블을 붙이지 않는다 — 번들에 없는 문구를 만들지 않는다. */}
      <Text size="sm" color="secondary">
        {`v${document.version} · ${new Intl.DateTimeFormat(language).format(
          new Date(document.publishedAt),
        )}`}
      </Text>
      {/* 서버가 준 본문은 마크업이 아니라 텍스트다 — 줄바꿈만 살린다. */}
      <div className="text-primary whitespace-pre-line">{document.body}</div>
    </>
  )
}
