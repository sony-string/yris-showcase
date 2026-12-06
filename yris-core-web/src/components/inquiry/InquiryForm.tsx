import { useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { submitInquiry } from '@/api/inquiry'
import { myProfileQueryOptions } from '@/api/users'
import { InquiryField } from '@/components/inquiry/InquiryField'
import type { LockedEpisode } from '@/components/inquiry/EpisodeField'
import {
  initialFormValues,
  validateSubmission,
  type InquiryFieldValue,
} from '@/components/inquiry/form-schema'
import { canAssembleForm, submitLabelKey } from '@/components/inquiry/form-text'
import { inquiryErrorKey } from '@/components/inquiry/inquiry-errors'
import { useLanguage } from '@/hooks/use-language'
import { track } from '@/lib/analytics'
import type { InquiryFormDefinition, InquiryScope } from '@/schemas/inquiry'

/**
 * 문의 폼 — 조립·검증·제출을 한 자리에서 진다.
 *
 * 고객센터 페이지와 가이드 신고 모달 두 곳이 쓴다. 두 화면이 각자 폼을 조립하면 검증 규칙이 두
 * 벌이 되고, 그 어긋남은 "페이지에서는 통과하는데 모달에서는 막힌다"로만 드러난다.
 *
 * **입력 값은 이 컴포넌트의 로컬 상태다.** 카테고리를 바꾸면 부모가 `key`로 이 컴포넌트를 새로
 * 만들어 값을 버리고, 표시 언어가 바뀔 때는 그대로 둔다 — 언어는 문구를 갈 뿐 사용자가 쓴
 * 내용을 무효로 만들지 않는다.
 */

interface InquiryFormProps {
  definition: InquiryFormDefinition
  scope: InquiryScope
  slug: string
  /** 회차를 라우트 값으로 잠근다(가이드에서 연 신고). */
  locked?: { episode: LockedEpisode }
  /** 목차 선택지를 그 페이지에 실제로 있는 블록으로 좁힌다. */
  blockTypes?: string[]
  /** 첫 값 — 검색어에서 온 작품명, 선택 칩에서 온 인용문 같은 진입 맥락이다. */
  initial?: Record<string, unknown>
  /** 접수 성공 — 보낸 본문을 함께 준다(방문 분석이 신고한 블록 종류를 읽는다). */
  onSubmitted: (body: Record<string, unknown>) => void
}

export function InquiryForm({
  definition,
  scope,
  slug,
  locked,
  blockTypes,
  initial,
  onSubmitted,
}: InquiryFormProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const formRef = useRef<HTMLFormElement>(null)
  const replyEmailId = useId()
  const [values, setValues] = useState(() =>
    initialFormValues(definition.fields, {
      ...initial,
      ...(locked === undefined
        ? {}
        : {
            episode: {
              animeId: locked.episode.animeId,
              seasonNumber: locked.episode.seasonNumber,
              episodeNumber: locked.episode.episodeNumber,
            },
          }),
    }),
  )
  const [errors, setErrors] = useState<Record<string, string>>({})
  const { data: profile } = useQuery({
    ...myProfileQueryOptions,
    enabled: scope === 'member',
  })
  const submit = useMutation({
    mutationFn: (body: Record<string, unknown>) =>
      submitInquiry(scope, slug, body),
    // 접수는 멱등이 아니다 — 자동 재시도는 중복 접수를 만든다. 재제출은 사용자 몫이다.
    retry: false,
    onSuccess: (_, body) => onSubmitted(body),
    onError: () =>
      track('inquiry_submit_fail', {
        inquiry_category: slug,
        fail_reason: 'server',
      }),
  })

  // 모르는 입력 종류나 이름 없는 칸이 있으면 이 화면으로는 채울 수 없는 폼이다.
  if (!canAssembleForm(slug, definition.fields)) {
    return (
      <p role="status" className="text-primary text-sm">
        {t('support.error.needsUpdate')}
      </p>
    )
  }

  function handleChange(name: string, value: InquiryFieldValue) {
    setValues((previous) => ({ ...previous, [name]: value }))
    // 고치기 시작하면 이전 안내를 걷는다 — 고친 뒤에도 남아 있는 경고는 거짓말이다.
    setErrors((previous) =>
      name in previous
        ? Object.fromEntries(
            Object.entries(previous).filter(([key]) => key !== name),
          )
        : previous,
    )
  }

  function focusFirstError(fieldErrors: Record<string, string>) {
    const first = definition.fields.find((field) => field.name in fieldErrors)
    if (first === undefined) return
    // 회차 칸은 이름이 붙은 입력이 아니라 세 컨트롤이라 첫 칸인 작품 검색으로 보낸다.
    const name = first.kind === 'episode' ? 'animeSearch' : first.name
    const element = formRef.current?.elements.namedItem(name)
    if (element instanceof HTMLElement) element.focus()
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const result = validateSubmission(definition.fields, values, language)
    if (!result.ok) {
      track('inquiry_submit_fail', {
        inquiry_category: slug,
        fail_reason: 'validation',
      })
      setErrors(result.errors)
      focusFirstError(result.errors)
      return
    }
    setErrors({})
    submit.mutate(result.body)
  }

  return (
    // noValidate — 검증 게이트는 Zod 하나다. 브라우저 내장 검사가 먼저 물면 안내 문구가
    // 브라우저·언어마다 갈려 필드별 안내가 성립하지 않는다.
    <form
      ref={formRef}
      onSubmit={handleSubmit}
      noValidate
      className="flex flex-col gap-5"
    >
      {definition.fields.map((field) => (
        <InquiryField
          key={field.name}
          slug={slug}
          scope={scope}
          field={field}
          value={values[field.name]}
          error={errors[field.name]}
          lockedEpisode={locked?.episode}
          blockTypes={field.name === 'blockType' ? blockTypes : undefined}
          onChange={(value) => handleChange(field.name, value)}
        />
      ))}

      {/* 회원은 계정 이메일로 답을 받는다 — 보여 주되 요청에는 싣지 않는다(서버가 계정에서 읽는다).
          프로필 조회가 늦거나 실패해도 칸 자체는 둔다: 값이 비는 것과 「답이 어디로 가는지 화면이
          말하지 않는 것」은 다르고, 접수는 그 값 없이도 성립한다.

          입력 요소가 아니라 문단이다. 읽기 전용 input 은 여전히 눌리고 초점을 받아 테두리가
          빛나는데, 고칠 수 없는 칸이 고칠 수 있는 칸처럼 반응하면 사용자는 몇 번 눌러 보고
          나서야 아니라는 걸 안다. 값을 바꿀 수 없고 전송되지도 않는 것은 폼 컨트롤이 아니다. */}
      {scope === 'member' && (
        <div className="flex flex-col gap-1.5">
          <span id={replyEmailId} className="text-primary text-sm font-medium">
            {t('support.field.replyEmail')}
          </span>
          <p
            data-clarity-mask="true"
            aria-labelledby={replyEmailId}
            className="border-border bg-muted text-secondary flex h-11 w-full items-center rounded-xl border px-3 text-sm"
          >
            {profile?.email ?? ''}
          </p>
          <p className="text-secondary text-xs">
            {t('support.memberEmail.helper')}
          </p>
        </div>
      )}

      {submit.isError && (
        <p role="alert" className="text-error text-sm">
          {t(inquiryErrorKey(submit.error))}
        </p>
      )}

      <Button
        type="submit"
        variant="primary"
        label={t(submitLabelKey(slug))}
        isLoading={submit.isPending}
        // 연타는 중복 접수가 된다 — 응답이 올 때까지 닫아 둔다.
        isDisabled={submit.isPending}
      />
    </form>
  )
}
