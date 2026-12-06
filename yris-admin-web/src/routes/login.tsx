import { useId, useState } from 'react'
import type { FormEvent } from 'react'
import { Button } from '@astryxdesign/core'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { z } from 'zod'
import { adminSessionQueryOptions, login } from '@/api/auth'
import { ApiError } from '@/lib/fetch-client'
import { endSession } from '@/lib/session-end'

/**
 * 어드민 로그인 페이지 (SPEC-FDH-133-auth-fe §2 · FR-1·FR-3·FR-6).
 *
 * 조형·문구의 정본은 Figma `133.1A~1D`(node 1354:2 · 1355:79 · 1355:101 · 1355:38093) 실측이다.
 * 사이드바 없이 컨텐츠만 그려지는 것은 `__root.tsx`의 골격 분기가 맡는다(US-3 AC3).
 */

/** 복귀 경로가 없거나 검증에 걸렸을 때 갈 자리. `/`는 index 라우트가 첫 메뉴로 보낸다. */
const SHELL_ROOT_PATH = '/'

/** 어드민 웹에는 i18n을 두지 않으므로 문구를 코드에 직접 쓴다(FDH-131 확정). */
const EMPTY_ID_MESSAGE = '아이디를 입력해 주세요.'
const EMPTY_PASSWORD_MESSAGE = '비밀번호를 입력해 주세요.'

/**
 * 오류 슬러그 → 화면 문구 (SPEC §3.3). **`type` 슬러그가 분기의 유일한 기준**이고
 * HTTP 상태·`detail`을 보지 않는다. 매핑에 없는 슬러그는 폴백으로 떨어져 화면이 안 깨진다.
 * `invalid-credentials`의 문구는 시안 `133.1D`의 알림 박스 문구 그대로다.
 */
const LOGIN_ERROR_MESSAGES: Record<string, string> = {
  'invalid-credentials': '아이디 또는 비밀번호가 올바르지 않습니다',
  'invalid-request': '입력값을 확인해 주세요',
}

/** 슬러그를 얻지 못한 실패(네트워크·5xx·본문 파싱 실패)가 여기로 온다. */
const LOGIN_ERROR_FALLBACK = '로그인에 실패했습니다. 잠시 후 다시 시도해 주세요'

const loginSearchSchema = z.object({
  /** 가드가 담아 준 원래 경로. 사용자가 만든 값이 아니라 그대로 믿지 않는다(§3.5). */
  redirect: z.string().optional(),
})

export const Route = createFileRoute('/login')({
  validateSearch: loginSearchSchema,
  component: LoginPage,
})

/**
 * 복귀 경로 검증 (SPEC §3.5).
 *
 * ⚠ 검증이 없으면 `?redirect=https://…` 한 줄이 로그인 직후 외부 사이트로 튕겨 보내는
 * 통로가 된다. `//`·`/\`는 브라우저가 프로토콜 상대 URL로 읽어 같은 결과를 낸다.
 */
function resolveRedirectPath(raw: string | undefined): string {
  if (raw === undefined) return SHELL_ROOT_PATH
  if (!raw.startsWith('/')) return SHELL_ROOT_PATH
  if (raw.startsWith('//') || raw.startsWith('/\\')) return SHELL_ROOT_PATH

  return raw
}

function LoginPage() {
  const { redirect } = Route.useSearch()
  const navigate = useNavigate()
  const queryClient = useQueryClient()

  const idFieldId = useId()
  const idErrorId = useId()
  const passwordFieldId = useId()
  const passwordErrorId = useId()

  const [id, setId] = useState('')
  const [password, setPassword] = useState('')
  const [idError, setIdError] = useState<string | null>(null)
  const [passwordError, setPasswordError] = useState<string | null>(null)
  const [formError, setFormError] = useState<string | null>(null)

  const loginMutation = useMutation({
    mutationFn: login,
    onSuccess: async (session) => {
      // 로그인 응답이 세션 조회와 같은 스키마라 그대로 캐시에 넣는다 — 이동 직후 가드가
      // 추가 왕복 없이 통과한다(ARCH §9).
      queryClient.setQueryData(adminSessionQueryOptions.queryKey, session)
      await navigate({ href: resolveRedirectPath(redirect) })
    },
    onError: (error) => {
      const slug = error instanceof ApiError ? error.type : null

      if (slug === 'unauthenticated') {
        // 문구 없이 세션 종료 처리로 넘긴다(SPEC §3.3).
        void endSession()
        return
      }

      setFormError(
        (slug !== null && LOGIN_ERROR_MESSAGES[slug]) || LOGIN_ERROR_FALLBACK,
      )
    },
  })

  const isSubmitting = loginMutation.isPending

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()

    // 트림 후 빈 ID는 서버가 400으로 거절하는 값이라 왕복을 만들지 않는다(US-1 AC4).
    // 비밀번호는 트림하지 않는다 — 앞뒤 공백도 비밀번호의 일부다(auth-be §3.1).
    const isIdEmpty = id.trim() === ''
    const isPasswordEmpty = password === ''

    setIdError(isIdEmpty ? EMPTY_ID_MESSAGE : null)
    setPasswordError(isPasswordEmpty ? EMPTY_PASSWORD_MESSAGE : null)
    setFormError(null)

    if (isIdEmpty || isPasswordEmpty) return

    loginMutation.mutate({ id, password })
  }

  return (
    <form
      onSubmit={handleSubmit}
      className="bg-surface border-border flex w-[440px] flex-col gap-7 rounded-lg border p-10"
    >
      <div className="flex w-full flex-col gap-3.5">
        {/* 워드마크 Compact — 로고 36px + 로고타입 22px(시안 컴포넌트 40:29). 사이드바의 것과
            달리 링크가 아니라 표식이라 그쪽 마크업을 공용화하지 않는다. */}
        <div className="flex items-center gap-2">
          <img
            src="/images/yris-logo.png"
            alt=""
            className="size-9 object-contain"
          />
          <span className="text-accent text-[22px] leading-[normal] font-medium tracking-[-0.22px]">
            YRIS
          </span>
        </div>

        <div className="flex w-full flex-col gap-1">
          <p className="text-brand-coral text-[11px] leading-[normal] font-bold tracking-[1.32px]">
            ADMIN CONSOLE
          </p>
          <h1 className="text-primary text-[24px] leading-[normal] font-bold">
            어드민 로그인
          </h1>
          <p className="text-secondary text-[12px] leading-[normal] font-medium">
            등록된 운영 계정만 들어올 수 있습니다.
          </p>
        </div>
      </div>

      <div className="flex w-full flex-col gap-4">
        <LoginField
          fieldId={idFieldId}
          errorId={idErrorId}
          label="아이디"
          placeholder="아이디를 입력하세요"
          value={id}
          onChange={setId}
          error={idError}
          isDisabled={isSubmitting}
        />
        <LoginField
          fieldId={passwordFieldId}
          errorId={passwordErrorId}
          label="비밀번호"
          type="password"
          placeholder="비밀번호를 입력하세요"
          value={password}
          onChange={setPassword}
          error={passwordError}
          isDisabled={isSubmitting}
        />
      </div>

      <div className="flex w-full flex-col gap-3.5">
        {formError !== null && (
          <p
            role="alert"
            className="bg-surface border-error text-error w-full rounded-sm border px-3.5 py-3 text-[12px] leading-[normal] font-medium"
          >
            {formError}
          </p>
        )}

        {/* 안내가 떠 있는 동안에도 버튼은 계속 눌린다 — 막힌 이유를 모른 채 비활성인 상태를
            만들지 않는다(SPEC §2). 비활성은 요청이 나가 있는 동안뿐이다(시안 `133.1C`).
            높이 44px·라벨 17px는 시안의 `--size-element-xl`인데 Astryx Button이 크기로
            열어 두지 않아 유틸리티로 덮는다 — utilities 레이어가 마지막이라 이긴다. */}
        <Button
          type="submit"
          variant="primary"
          size="lg"
          label={isSubmitting ? '확인 중…' : '로그인'}
          isDisabled={isSubmitting}
          className="h-11 w-full justify-start rounded-md [&_span]:text-[17px]"
        />

        <p className="text-secondary w-full text-[11px] leading-[normal] font-medium">
          가입·비밀번호 재설정 경로는 없습니다. 계정 문의는 운영 담당자에게.
        </p>
      </div>
    </form>
  )
}

interface LoginFieldProps {
  fieldId: string
  errorId: string
  label: string
  type?: 'text' | 'password'
  placeholder: string
  value: string
  onChange: (value: string) => void
  error: string | null
  isDisabled: boolean
}

/**
 * 로그인 폼의 한 칸 — 라벨 · 입력 · 안내 문구 (시안 `Field / 아이디`·`Field / 비밀번호`).
 *
 * Astryx `TextInput`을 쓰지 않는다 — 그 컴포넌트의 높이가 sm 28 · md 32 · lg 36 셋뿐이라
 * 시안의 52px를 낼 수 없고, 라벨·상태 문구의 크기와 간격도 자체 규칙을 따른다.
 */
function LoginField({
  fieldId,
  errorId,
  label,
  type = 'text',
  placeholder,
  value,
  onChange,
  error,
  isDisabled,
}: LoginFieldProps) {
  const hasError = error !== null

  return (
    <div className="flex w-full flex-col gap-1.5">
      <label
        htmlFor={fieldId}
        className="text-secondary text-[11px] leading-[normal] font-bold tracking-[0.66px]"
      >
        {label}
      </label>

      <input
        id={fieldId}
        type={type}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        placeholder={placeholder}
        disabled={isDisabled}
        aria-invalid={hasError}
        aria-describedby={hasError ? errorId : undefined}
        // 제출 중에는 배경이 body 톤으로 내려앉는다(시안 `133.1C`).
        className={`text-primary placeholder:text-secondary disabled:bg-body h-[52px] w-full rounded-sm border px-4 text-[14px] font-medium ${
          hasError ? 'border-error' : 'border-border bg-surface'
        }`}
      />

      {hasError && (
        <p
          id={errorId}
          className="text-error w-full text-[11px] leading-[normal] font-medium"
        >
          {error}
        </p>
      )}
    </div>
  )
}
