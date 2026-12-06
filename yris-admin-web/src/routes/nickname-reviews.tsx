import { useEffect, useRef, useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Banner,
  InternationalizationProvider,
  Pagination,
  SegmentedControl,
  SegmentedControlItem,
} from '@astryxdesign/core'
import { z } from 'zod'
import {
  confirmNicknameReview,
  nicknameReviewPageQueryOptions,
} from '@/api/nickname-reviews'
import { AreaError } from '@/components/AreaError'
import { NICKNAME_REVIEW_FILTERS } from '@/schemas/nickname-reviews'
import type {
  NicknameReviewFilter,
  NicknameReviewRow,
} from '@/schemas/nickname-reviews'
import { nicknameWithCode } from './-members/messages'
import { CARD } from './-members/ui'
import { NicknameReviewTable } from './-nickname-reviews/NicknameReviewTable'
import {
  EMPTY_MESSAGES,
  FILTER_LABELS,
  LEGEND_TIER_TEXT,
  NICKNAME_REVIEW_MESSAGES,
  classifyConfirmError,
  countText,
  listFailureMessage,
  rangeText,
} from './-nickname-reviews/messages'
import { TIER_CLASSES } from './-nickname-reviews/score'

/** Astryx 기본 문구가 영어라 이 화면에서 쓰는 조작 이름만 한국어로 덮는다(회원 목록 선례). */
const PAGINATION_MESSAGES = {
  ko: {
    '@astryx.pagination.label': '닉네임 검토 목록 페이지',
    '@astryx.pagination.previous': '이전 페이지',
    '@astryx.pagination.next': '다음 페이지',
    '@astryx.pagination.goToPage': '{page, number}페이지',
  },
}

const DEFAULT_FILTER: NicknameReviewFilter = 'UNREVIEWED'

/**
 * 거르기와 쪽 번호의 유일한 원천은 주소다 — 새로고침과 링크 공유가 그대로 성립하고, 회원 상세에
 * 다녀와 뒤로 가기를 하면 같은 거르기·쪽이 돌아온다.
 *
 * 기본값(미확인 · 1쪽)은 주소에 남기지 않는다. 손으로 고친 어휘 밖 값은 `catch`가 기본값으로
 * 접는다 — 화면이 죽는 대신 기본 목록으로 돌아가는 것이 어드민이 잃는 것이 적은 실패다.
 */
const nicknameReviewsSearchSchema = z.object({
  status: z.enum(NICKNAME_REVIEW_FILTERS).optional().catch(undefined),
  page: z.coerce.number().int().positive().optional().catch(undefined),
})

/**
 * 닉네임 검토 — 거르기 · 표 · 쪽 나누기. 짜임은 회원 목록을 따른다.
 *
 * 로더를 두지 않는다 — 거르기를 누르면 주소와 버튼이 바로 바뀌고, 받는 동안에는 이전 행이 자리를
 * 지킨다. 조회 실패도 이 화면 안에서 다시 시도한다(`AreaError`).
 */
export const Route = createFileRoute('/nickname-reviews')({
  validateSearch: nicknameReviewsSearchSchema,
  component: NicknameReviewsPage,
})

/** 표 위 안내 한 줄 — 확인 성공이거나 확인 실패. */
type NoticeBody =
  | { status: 'success'; title: string; description: string }
  | { status: 'error'; title: string }

/** `id`가 바뀌면 같은 문면도 새로 그려 다시 읽어 준다(배너 `key`). */
type Notice = NoticeBody & { id: number }

function NicknameReviewsPage() {
  const search = Route.useSearch()
  const navigate = Route.useNavigate()
  const queryClient = useQueryClient()
  const status = search.status ?? DEFAULT_FILTER
  const page = search.page ?? 1

  const list = useQuery(nicknameReviewPageQueryOptions({ status, page }))

  const [notice, setNotice] = useState<Notice | null>(null)
  const noticeCount = useRef(0)

  function showNotice(next: NoticeBody) {
    noticeCount.current += 1
    setNotice({ ...next, id: noticeCount.current })
  }

  /** 지금 보는 거르기는 바로 다시 받고, 나머지 거르기는 다음에 열 때 받는다. */
  function reloadLists() {
    return queryClient.invalidateQueries({ queryKey: ['nickname-reviews'] })
  }

  const confirm = useMutation({
    mutationFn: (row: NicknameReviewRow) =>
      confirmNicknameReview(row.uid, { judgedNickname: row.judgedNickname }),
    onMutate: () => setNotice(null),
    /**
     * 목록을 다시 받은 뒤에 안내를 세운다 — 안내가 뜬 순간 그 행이 이미 걷혀 있어야(미확인 보기)
     * 「확인했어요」와 화면이 어긋나지 않는다. 그동안 그 행 버튼은 계속 돈다.
     */
    onSuccess: async (result) => {
      await reloadLists()
      showNotice({
        status: 'success',
        title: NICKNAME_REVIEW_MESSAGES.confirmedTitle,
        description: nicknameWithCode(result.nickname, result.nicknameCode),
      })
    },
    onError: async (error) => {
      const failure = classifyConfirmError(error)
      if (failure.reload) await reloadLists()
      showNotice({ status: 'error', title: failure.message })
    },
  })

  // 지금 조건의 응답(이전 행 대역이 아닌 것)이 마지막 쪽 뒤면 마지막 쪽으로 되돌린다. 기록을 남기지
  // 않는다 — 남기면 뒤로 가기가 없어진 쪽으로 돌아가 그 자리에서 다시 되돌림이 일어난다.
  const settled = list.data !== undefined && !list.isPlaceholderData
  const lastPage = list.data
    ? Math.max(
        1,
        Math.ceil(list.data.response.totalCount / list.data.response.size),
      )
    : 1
  const isOutOfRange = settled && list.data.request.page > lastPage
  useEffect(() => {
    if (!isOutOfRange) return
    void navigate({
      search: (previous) => ({
        ...previous,
        page: lastPage === 1 ? undefined : lastPage,
      }),
      replace: true,
    })
  }, [isOutOfRange, lastPage, navigate])

  function handleFilterChange(value: string) {
    const next =
      NICKNAME_REVIEW_FILTERS.find((filter) => filter === value) ??
      DEFAULT_FILTER
    setNotice(null)
    // 거르기가 바뀌면 첫 쪽으로 간다 — 3쪽에서 바꾸면 빈 화면이 뜬다.
    void navigate({
      search: { status: next === DEFAULT_FILTER ? undefined : next },
    })
  }

  function handlePageChange(next: number) {
    setNotice(null)
    void navigate({
      search: (previous) => ({
        ...previous,
        page: next === 1 ? undefined : next,
      }),
    })
  }

  const shown = list.data
  const pendingUid = confirm.isPending ? (confirm.variables?.uid ?? null) : null

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-col gap-[7px]">
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-primary text-[26px] leading-[34px] font-bold">
            {NICKNAME_REVIEW_MESSAGES.title}
          </h1>
          {shown !== undefined && !list.isError && (
            <CountChip isEmpty={shown.response.totalCount === 0}>
              {countText(shown.response.totalCount)}
            </CountChip>
          )}
        </div>
        <p className="text-secondary text-[13px]">
          {NICKNAME_REVIEW_MESSAGES.subtitle}
        </p>
      </header>

      <div className="flex flex-wrap items-center gap-3">
        <SegmentedControl
          label={NICKNAME_REVIEW_MESSAGES.filterLabel}
          size="sm"
          value={status}
          onChange={handleFilterChange}
        >
          {NICKNAME_REVIEW_FILTERS.map((filter) => (
            <SegmentedControlItem
              key={filter}
              value={filter}
              label={FILTER_LABELS[filter]}
            />
          ))}
        </SegmentedControl>
        {shown !== undefined &&
          !list.isError &&
          shown.response.items.length > 0 && <ScoreLegend />}
      </div>

      {notice !== null &&
        (notice.status === 'success' ? (
          <Banner
            key={notice.id}
            status="success"
            title={notice.title}
            description={notice.description}
          />
        ) : (
          <Banner key={notice.id} status="error" title={notice.title} />
        ))}

      {/* 표는 흰 면 위에 올린다 — 회색 바닥과 흰 면이 갈려야 표의 좌우 끝이 읽힌다(회원 목록). */}
      <div className={`${CARD} overflow-hidden`}>
        {list.isError ? (
          <AreaError
            area={NICKNAME_REVIEW_MESSAGES.listArea}
            message={listFailureMessage(list.error)}
            onRetry={() => void list.refetch()}
          />
        ) : shown === undefined ||
          // 마지막 쪽 뒤로 와서 되돌리는 중이다 — 빈 쪽을 「없음」으로 보이지 않는다.
          (shown.response.items.length === 0 &&
            shown.response.totalCount > 0) ? (
          <p className="text-secondary py-16 text-center text-[13px]">
            {NICKNAME_REVIEW_MESSAGES.loading}
          </p>
        ) : shown.response.totalCount === 0 ? (
          <p
            role="status"
            className="text-primary py-16 text-center text-[16px] font-bold"
          >
            {EMPTY_MESSAGES[shown.request.status]}
          </p>
        ) : (
          <>
            <NicknameReviewTable
              rows={shown.response.items}
              pendingUid={pendingUid}
              onConfirm={(row) => confirm.mutate(row)}
            />
            <div className="border-border bg-muted/40 flex flex-wrap items-center justify-between gap-4 border-t px-5 py-2.5">
              <p className="text-secondary text-[11px]">
                {rangeText(
                  shown.response.page,
                  shown.response.size,
                  shown.response.items.length,
                  shown.response.totalCount,
                )}
              </p>
              <InternationalizationProvider
                locale="ko"
                overrides={PAGINATION_MESSAGES}
              >
                <Pagination
                  page={shown.response.page}
                  onChange={handlePageChange}
                  totalItems={shown.response.totalCount}
                  pageSize={shown.response.size}
                />
              </InternationalizationProvider>
            </div>
          </>
        )}
      </div>
    </section>
  )
}

/** 머리 건수 칩 — 0건이면 회색으로 가라앉힌다(회원 목록과 같은 모양). */
function CountChip({
  isEmpty,
  children,
}: {
  isEmpty: boolean
  children: string
}) {
  return (
    <span
      className={`inline-flex items-center rounded-full px-3 py-2 text-[11px] leading-none font-bold whitespace-nowrap ${
        isEmpty
          ? 'bg-border text-secondary'
          : 'bg-brand-coral-tint text-flag-text'
      }`}
    >
      {children}
    </span>
  )
}

/**
 * 점수 색 범례 — 비율로 말한다. 기준값은 행·질문마다 달라(판정 당시 값) 숫자 하나로 말할 수 없다. 칸마다
 * 판정 당시 기준값은 툴팁으로 보인다.
 */
function ScoreLegend() {
  return (
    <p className="text-secondary/70 ml-auto flex flex-wrap items-center gap-2 text-[10px]">
      <span>{NICKNAME_REVIEW_MESSAGES.legend}</span>
      <span
        className={`rounded-[6px] px-1.5 py-[3px] leading-none ${TIER_CLASSES.caution}`}
      >
        {LEGEND_TIER_TEXT.caution}
      </span>
      <span
        className={`rounded-[6px] px-1.5 py-[3px] leading-none ${TIER_CLASSES.high}`}
      >
        {LEGEND_TIER_TEXT.high}
      </span>
    </p>
  )
}
