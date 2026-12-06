import { useState } from 'react'
import type { FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { inquiryCategoryListQueryOptions } from '@/api/inquiries'
import { INQUIRY_STATUSES, INQUIRY_STATUS_LABELS } from '@/schemas/inquiries'
import type { InquiryStatus } from '@/schemas/inquiries'
import { INQUIRY_MESSAGES } from './messages'

/**
 * 목록 좁히기 — 카테고리·상태·제출자.
 *
 * 앞의 둘은 고르는 순간 적용되고 제출자만 Enter 로 확정한다. uid 는 붙여 넣는 값이라 글자마다
 * 조회를 내보내면 형식이 안 맞는 중간값으로 400 이 쌓인다.
 *
 * **형식 판정은 보내기 전에 화면이 한다.** 서버도 같은 판정을 하지만, 그 400 은 필터가 통째로
 * 풀리는 배너로 이어져 사용자가 방금 고친 조건을 잃는다 — uid 오타는 흔한 입력 실수다.
 */

/** 대외 식별자의 형식 — 서버가 받는 것과 같은 모양이다. */
const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function isSubmitterUid(value: string): boolean {
  return UUID_PATTERN.test(value)
}

interface InquiryFiltersProps {
  category?: string
  status?: InquiryStatus
  submitterUid?: string
  onChange: (
    next: Partial<{
      category?: string
      status?: InquiryStatus
      submitterUid?: string
    }>,
  ) => void
}

export function InquiryFilters({
  category,
  status,
  submitterUid,
  onChange,
}: InquiryFiltersProps) {
  const categories = useQuery(inquiryCategoryListQueryOptions)
  const categoryOptions = categories.data?.items ?? []
  const [uidDraft, setUidDraft] = useState(submitterUid ?? '')
  const [isUidInvalid, setIsUidInvalid] = useState(false)

  /**
   * 주소가 밖에서 바뀌면 입력란도 따라간다 — 뒤로 가기, 그리고 **400 복구로 필터가 통째로
   * 풀렸을 때**가 그 경우다. 버퍼를 놔두면 목록은 전체인데 입력란만 필터가 걸린 것처럼 보인다.
   *
   * 확정 직후에는 두 값이 같아 아무 일도 하지 않는다(렌더 중 조정 패턴).
   */
  const [appliedUid, setAppliedUid] = useState(submitterUid)
  if (submitterUid !== appliedUid) {
    setAppliedUid(submitterUid)
    setUidDraft(submitterUid ?? '')
    setIsUidInvalid(false)
  }

  function handleUidSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const value = uidDraft.trim()
    if (value === '') {
      setIsUidInvalid(false)
      onChange({ submitterUid: undefined })
      return
    }
    if (!isSubmitterUid(value)) {
      setIsUidInvalid(true)
      return
    }
    setIsUidInvalid(false)
    onChange({ submitterUid: value })
  }

  return (
    /* 좁히기 줄은 알약 세 개다(시안) — 라벨을 컨트롤 안에 넣어 줄 높이를 한 칸으로 눌러야
       그 아래 표가 화면 위쪽에서 시작한다. */
    <div className="flex flex-wrap items-start gap-2">
      <label className="border-border bg-surface flex h-9 items-center gap-2 rounded-full border pr-3 pl-3.5">
        <span className="text-secondary text-[12px]">카테고리</span>
        <select
          value={category ?? ''}
          onChange={(event) =>
            onChange({
              category:
                event.target.value === '' ? undefined : event.target.value,
            })
          }
          className="text-primary bg-transparent text-[13px] font-bold outline-none"
        >
          <option value="">전체</option>
          {/* 걸린 조건이 목록에 없을 때 — 카테고리 조회가 실패했거나 주소의 이름이 어휘 밖이다.
              자리를 만들어 주지 않으면 목록은 걸러진 채인데 셀렉트만 「전체」로 보인다. */}
          {category !== undefined &&
            !categoryOptions.some((row) => row.slug === category) && (
              <option value={category}>{category}</option>
            )}
          {categoryOptions.map((row) => (
            <option key={row.slug} value={row.slug}>
              {/* 숨긴 카테고리도 고를 수 있다 — 이미 접수된 문의를 걸러 봐야 한다. */}
              {row.hidden ? `${row.label} (숨김)` : row.label}
            </option>
          ))}
        </select>
      </label>

      <label className="border-border bg-surface flex h-9 items-center gap-2 rounded-full border pr-3 pl-3.5">
        <span className="text-secondary text-[12px]">상태</span>
        <select
          value={status ?? ''}
          onChange={(event) =>
            onChange({
              status:
                event.target.value === ''
                  ? undefined
                  : (event.target.value as InquiryStatus),
            })
          }
          className="text-primary bg-transparent text-[13px] font-bold outline-none"
        >
          <option value="">전체</option>
          {INQUIRY_STATUSES.map((value) => (
            <option key={value} value={value}>
              {INQUIRY_STATUS_LABELS[value]}
            </option>
          ))}
        </select>
      </label>

      <form onSubmit={handleUidSubmit} className="flex flex-col gap-1">
        <span
          className={`bg-surface relative flex h-9 items-center gap-2 rounded-full border pr-8 pl-3.5 ${
            isUidInvalid ? 'border-error' : 'border-border'
          }`}
        >
          <label htmlFor="submitter-uid" className="text-secondary text-[12px]">
            제출자
          </label>
          <input
            id="submitter-uid"
            value={uidDraft}
            /* 보이는 글자는 「제출자」지만 읽어 주는 이름에는 무엇을 넣는 칸인지가 남아야 한다. */
            aria-label="제출자 uid"
            aria-invalid={isUidInvalid}
            aria-describedby={isUidInvalid ? 'submitter-uid-error' : undefined}
            placeholder="uid 입력"
            onChange={(event) => {
              setUidDraft(event.target.value)
              setIsUidInvalid(false)
            }}
            className="text-primary placeholder:text-secondary w-[300px] bg-transparent text-[13px] font-bold outline-none"
          />
          {uidDraft !== '' && (
            <button
              type="button"
              aria-label="제출자 uid 지우기"
              onClick={() => {
                setUidDraft('')
                setIsUidInvalid(false)
                onChange({ submitterUid: undefined })
              }}
              className="text-secondary absolute top-1/2 right-2.5 size-5 -translate-y-1/2"
            >
              ×
            </button>
          )}
        </span>
        {isUidInvalid && (
          <p id="submitter-uid-error" className="text-error pl-3.5 text-[11px]">
            {INQUIRY_MESSAGES.uidFormat}
          </p>
        )}
      </form>
    </div>
  )
}
