import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import { INQUIRY_PAGE_SIZE } from '@/api/inquiries'
import { currentMockAccountId } from '@/mocks/session-state'
import type {
  InquiryCategoryRow,
  InquiryDetail,
  InquiryStatus,
  InquirySubmitter,
} from '@/schemas/inquiries'

/**
 * 문의 처리 목 (계약 정본은 SPEC-FDH-14-admin-api §3).
 *
 * **목이 곧 계약 예시다.** 제출자 다섯 경우·신고 맥락 있는 행과 없는 행·담당자가 남인 처리중
 * 행이 한 응답 안에 섞여 있는 것은 그 값마다 화면이 달라야 하기 때문이다. 응답 필드도 전부
 * 채운다 — 목과 실서버가 어긋나면 실제로 붙이는 시점에 처음 드러난다.
 *
 * 전환은 목 안의 값을 실제로 고치고, 서버와 **같은 전이표**를 따른다: 접수→처리중,
 * 처리중→종결(담당자 본인), 같은 상태 재요청(담당자 본인) 셋만 성공이고 나머지는 409다.
 * 목이 느슨하면 화면이 dev 에서만 도는 경로를 갖게 된다.
 */

/**
 * 전환을 찍는 계정 — **지금 로그인한 세션의 계정**이다.
 *
 * 서버가 세션 계정을 담당자로 남기므로 목도 같아야 한다. 고정값으로 두면 dev 에서 다른 계정으로
 * 들어간 사람이 자기가 잡은 문의를 종결하지 못한다.
 */
function actor(): string {
  return currentMockAccountId() ?? 'admin-example'
}

/** 초기 픽스처가 「내가 끝낸 문의」로 들고 있는 계정 — 테스트 유틸의 기본 계정과 같다. */
const ACTOR = 'admin-example'

/** 남이 잡고 있는 문의의 담당자 — 비담당자 화면이 목만으로 재현된다. */
const OTHER_ADMIN = 'admin-b'

function problem(
  status: number,
  type: string,
  detail: string,
  extra: Record<string, unknown> = {},
) {
  // `detail`은 진단용 영문이다 — 화면은 이것을 그리지 않는다.
  return HttpResponse.json(
    { type, title: type, status, detail, ...extra },
    { status },
  )
}

const CATEGORIES: InquiryCategoryRow[] = [
  {
    slug: 'anime-request',
    label: '작품 추가 요청',
    hidden: false,
    displayOrder: 1,
  },
  {
    slug: 'guide-error-report',
    label: '가이드 오류 신고',
    hidden: false,
    displayOrder: 2,
  },
  { slug: 'bug-report', label: '버그 리포트', hidden: false, displayOrder: 3 },
  {
    slug: 'feature-request',
    label: '기능 추가 요청',
    hidden: false,
    displayOrder: 4,
  },
  { slug: 'partnership', label: '제휴 문의', hidden: false, displayOrder: 5 },
  { slug: 'other', label: '기타', hidden: false, displayOrder: 6 },
  // 숨긴 카테고리도 필터 선택지에 남는다 — 이미 접수된 문의를 걸러 볼 수 있어야 한다.
  {
    slug: 'beta-feedback',
    label: '베타 피드백',
    hidden: true,
    displayOrder: 7,
  },
]

/** 문의가 3건인 회원 — 제출자 필터와 건수 링크가 이 uid 위에서 선다. */
const MEMBER_UID = '3f1d2c4e-8a90-4b71-9c22-5d6e7f801234'

function member(
  uid: string | null,
  name: string | null,
  email: string | null,
  emailVerified: boolean | null,
): InquirySubmitter {
  return { type: 'member', uid, name, email, emailVerified, emailStatus: null }
}

function visitor(
  email: string | null,
  emailStatus: 'present' | 'purged' | 'not-provided',
): InquirySubmitter {
  return {
    type: 'visitor',
    uid: null,
    name: null,
    email,
    emailVerified: null,
    emailStatus,
  }
}

function inquiry(
  id: number,
  overrides: Partial<InquiryDetail> & Pick<InquiryDetail, 'category'>,
): InquiryDetail {
  const categoryLabel =
    CATEGORIES.find((row) => row.slug === overrides.category)?.label ?? '기타'
  return {
    id,
    categoryLabel,
    status: 'received',
    displayTitle: `문의 ${id}`,
    submitter: visitor('visitor@example.com', 'present'),
    assigneeAdminId: null,
    report: null,
    createdAt: '2026-09-10T02:30:00Z',
    closedAt: null,
    title: null,
    content: '본문입니다.',
    requestedAnimeTitle: null,
    inProgressAt: null,
    closingNote: null,
    updatedAt: '2026-09-10T02:30:00Z',
    ...overrides,
  }
}

/**
 * 23건 — 쪽 나누기를 dev 에서 눈으로 볼 수 있어야 하고(10건 × 3쪽), 화면이 갈리는 행들이 첫
 * 쪽에 모여 있어야 목만 띄워도 전 경우가 보인다.
 */
function createInquiries(): InquiryDetail[] {
  const fixed: InquiryDetail[] = [
    inquiry(1042, {
      category: 'guide-error-report',
      displayTitle: '5화 이후 사건이 타임라인에 보여요',
      submitter: member(MEMBER_UID, '김민우', 'minwoo@example.com', false),
      report: {
        animeId: 501,
        seasonNumber: 1,
        episodeNumber: 5,
        animeTitle: '진격의 거인',
        blockType: 'timeline',
        reportType: 'spoiler',
        lang: 'ko',
      },
      content:
        '「용사 힘멜이 뽑지 못한 검」 부분에 대해:\n5화 기준인데 뒤 사건이 보입니다.',
      createdAt: '2026-09-14T05:12:00Z',
      updatedAt: '2026-09-14T05:12:00Z',
    }),
    inquiry(1041, {
      category: 'partnership',
      displayTitle: '광고 제휴 제안',
      title: '광고 제휴 제안',
      submitter: visitor('partner@example.com', 'present'),
      content: '제안 배경과 소속을 적습니다.',
      // 파기 예정일(접수 + 3년) 표시가 이 접수일 위에서 선다. 한낮(UTC)인 것은 시간대가
      // 달라도 같은 날짜로 읽히게 하려는 것이다 — 자정 근처 값은 CI 와 로컬에서 날짜가 갈린다.
      createdAt: '2026-09-03T12:00:00Z',
      updatedAt: '2026-09-03T12:00:00Z',
    }),
    inquiry(1040, {
      category: 'bug-report',
      displayTitle: '버튼이 눌리지 않아요',
      status: 'in-progress',
      // 담당자가 남인 처리중 — 비담당자 화면이 목만으로 재현된다.
      assigneeAdminId: OTHER_ADMIN,
      submitter: visitor(null, 'not-provided'),
      inProgressAt: '2026-09-12T08:00:00Z',
      createdAt: '2026-09-12T07:40:00Z',
      updatedAt: '2026-09-12T08:00:00Z',
    }),
    inquiry(1039, {
      category: 'anime-request',
      displayTitle: '원피스',
      requestedAnimeTitle: '원피스',
      content: null,
      submitter: member(MEMBER_UID, '김민우', 'minwoo@example.com', false),
      createdAt: '2026-09-11T03:00:00Z',
      updatedAt: '2026-09-11T03:00:00Z',
    }),
    inquiry(1038, {
      category: 'other',
      displayTitle: '저작권 관련 문의',
      status: 'completed',
      assigneeAdminId: ACTOR,
      submitter: visitor(null, 'purged'),
      closingNote: '메일로 회신함',
      inProgressAt: '2026-06-02T01:00:00Z',
      closedAt: '2026-06-02T05:00:00Z',
      createdAt: '2026-06-01T09:00:00Z',
      updatedAt: '2026-06-02T05:00:00Z',
    }),
    inquiry(1037, {
      category: 'feature-request',
      displayTitle: '다크 모드가 있으면 좋겠어요',
      // 탈퇴하고 계정이 파기된 회원 — 「회원이었다」만 남는다.
      submitter: member(null, null, null, null),
      createdAt: '2026-09-09T11:20:00Z',
      updatedAt: '2026-09-09T11:20:00Z',
    }),
    inquiry(1036, {
      category: 'guide-error-report',
      // 제목이 없는 문의의 표시 제목은 서버가 내용 첫 줄을 80자에서 자른 값이다 — 표가 그
      // 길이를 감당하는지 목에서도 보이게 실제 모양으로 둔다.
      displayTitle:
        '가이드에 적힌 설명이 원작과 다른 것 같아서 어디를 고쳐야 할지 정리해 보았는데요 우선 첫 번째…',
      submitter: member(MEMBER_UID, '김민우', 'minwoo@example.com', false),
      // 이름 없는 작품 + 0번 회차(특별편 번호 매김) + 「모르겠음」 목차 — 좌표는 있는데 이름과
      // 목차만 비는 조합이다. 0번은 양수 제약을 걸면 이 행 하나가 쪽 전체를 죽인다.
      report: {
        animeId: 777,
        seasonNumber: 1,
        episodeNumber: 0,
        animeTitle: null,
        blockType: null,
        reportType: 'fact-error',
        lang: 'en',
      },
      createdAt: '2026-09-08T04:00:00Z',
      updatedAt: '2026-09-08T04:00:00Z',
    }),
  ]

  // 나머지는 쪽 나누기용 — 같은 모양이라 화면이 새로 갈리지 않는다.
  const filler = Array.from({ length: 16 }, (_, index) =>
    inquiry(1035 - index, {
      category: 'bug-report',
      displayTitle: `제보 ${1035 - index}`,
      createdAt: `2026-09-0${(index % 8) + 1}T00:00:00Z`,
      updatedAt: `2026-09-0${(index % 8) + 1}T00:00:00Z`,
    }),
  )

  return [...fixed, ...filler]
}

let inquiries = createInquiries()

/** 테스트 간 격리 — 전환이 목 상태를 실제로 고치므로 파일마다 초기 상태에서 시작해야 한다. */
export function resetInquiryMocks(): void {
  inquiries = createInquiries()
}

const STATUSES: InquiryStatus[] = [
  'received',
  'in-progress',
  'completed',
  'no-reply-needed',
]

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/** 목록 한 줄 — 본문과 처리 기록을 뺀 나머지다. 빼는 것을 손으로 적어야 서버 계약과 대조된다. */
function toRow(detail: InquiryDetail) {
  return {
    id: detail.id,
    category: detail.category,
    categoryLabel: detail.categoryLabel,
    status: detail.status,
    displayTitle: detail.displayTitle,
    submitter: detail.submitter,
    assigneeAdminId: detail.assigneeAdminId,
    report: detail.report,
    createdAt: detail.createdAt,
    closedAt: detail.closedAt,
  }
}

export const inquiryHandlers: RequestHandler[] = [
  http.get('*/v1/inquiry-categories', () =>
    HttpResponse.json({ items: CATEGORIES }),
  ),

  http.get('*/v1/inquiries', ({ request }) => {
    const url = new URL(request.url)
    const category = url.searchParams.get('category')
    const status = url.searchParams.get('status')
    const submitterUid = url.searchParams.get('submitterUid')

    // 어휘 밖 값을 빈 결과로 흘리면 오타가 「문의 없음」으로 보인다 — 서버와 같이 400이다.
    if (category !== null && !CATEGORIES.some((row) => row.slug === category)) {
      return problem(400, 'invalid-query', `unknown category: ${category}`)
    }
    if (status !== null && !STATUSES.includes(status as InquiryStatus)) {
      return problem(400, 'invalid-query', `unknown status: ${status}`)
    }
    if (submitterUid !== null && !UUID_PATTERN.test(submitterUid)) {
      return problem(400, 'invalid-query', `submitterUid must be a uuid`)
    }

    const matched = inquiries.filter(
      (row) =>
        (category === null || row.category === category) &&
        (status === null || row.status === status) &&
        (submitterUid === null || row.submitter.uid === submitterUid),
    )
    const page = Number(url.searchParams.get('page') ?? '1')
    const size = Number(
      url.searchParams.get('size') ?? String(INQUIRY_PAGE_SIZE),
    )
    const from = (page - 1) * size

    // 범위 밖 쪽도 200이다 — 화면은 함께 오는 전체 건수로 쪽 번호를 다시 그린다.
    return HttpResponse.json({
      items: matched.slice(from, from + size).map(toRow),
      page,
      size,
      totalCount: matched.length,
    })
  }),

  http.get('*/v1/inquiries/:inquiryId', ({ params }) => {
    const found = inquiries.find((row) => row.id === Number(params.inquiryId))
    return found === undefined
      ? problem(404, 'inquiry-not-found', 'inquiry does not exist')
      : HttpResponse.json(found)
  }),

  http.post('*/v1/inquiries/:inquiryId/status', async ({ params, request }) => {
    const target = inquiries.find((row) => row.id === Number(params.inquiryId))
    if (target === undefined) {
      return problem(404, 'inquiry-not-found', 'inquiry does not exist')
    }
    const body = (await request.json()) as {
      status?: unknown
      note?: unknown
    }
    if (!STATUSES.includes(body.status as InquiryStatus)) {
      return problem(400, 'invalid-request', 'unknown status')
    }
    const requested = body.status as InquiryStatus
    const note = typeof body.note === 'string' ? body.note : null
    const now = new Date().toISOString()

    const conflict = () =>
      problem(409, 'inquiry-status-conflict', 'transition not allowed', {
        currentStatus: target.status,
        assigneeAdminId: target.assigneeAdminId,
      })

    if (requested === target.status) {
      // 같은 상태 재요청은 담당자 본인일 때만 재시도로 흡수한다.
      return target.assigneeAdminId === actor()
        ? HttpResponse.json(target)
        : conflict()
    }
    if (requested === 'in-progress' && target.status === 'received') {
      target.status = 'in-progress'
      target.assigneeAdminId = actor()
      target.inProgressAt = now
      target.updatedAt = now
      return HttpResponse.json(target)
    }
    if (
      (requested === 'completed' || requested === 'no-reply-needed') &&
      target.status === 'in-progress' &&
      target.assigneeAdminId === actor()
    ) {
      target.status = requested
      target.closingNote = note
      target.closedAt = now
      target.updatedAt = now
      return HttpResponse.json(target)
    }
    return conflict()
  }),
]
