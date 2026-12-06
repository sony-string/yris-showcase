import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import {
  GUIDE_REQUEST_SORTS,
  GUIDE_REQUEST_STATUS_FILTERS,
} from '@/schemas/guide-requests'
import type {
  GuideRequestRow,
  GuideRequestSort,
  GuideRequestStatusFilter,
} from '@/schemas/guide-requests'

/**
 * 가이드 요청 집계 목.
 *
 * 제목 없는 작품·커버 없는 작품·가이드가 공개된 작품이 한 목록에 섞여 있는 것은 그 값마다 화면이
 * 달라야 하기 때문이다. 좁히기와 정렬은 서버와 같은 규칙으로 목이 끝낸다 — 화면은 받은 순서를
 * 그대로 그린다.
 */

/** 목 포스터 — 2:3 판에 색 한 장. 실주소 대신 인라인 SVG라 로컬에서도 깨진 이미지가 안 뜬다. */
function mockCover(fill: string) {
  return `data:image/svg+xml;utf8,${encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="120" height="180"><rect width="120" height="180" fill="${fill}"/></svg>`,
  )}`
}

function row(
  animeId: number,
  titleKo: string | null,
  coverFill: string | null,
  guideStatus: GuideRequestRow['guideStatus'],
  memberCount: number,
  visitorCount: number,
  lastRequestedAt: string,
): GuideRequestRow {
  return {
    animeId,
    titleKo,
    coverAssetUrl: coverFill === null ? null : mockCover(coverFill),
    guideStatus,
    totalCount: memberCount + visitorCount,
    memberCount,
    visitorCount,
    lastRequestedAt,
  }
}

export const GUIDE_REQUEST_ROWS: GuideRequestRow[] = [
  row(
    21,
    '【최애의 아이】',
    '#c39bd3',
    'preparing',
    17,
    25,
    '2026-10-16T02:42:00Z',
  ),
  row(22, '황천의 츠가이', null, 'preparing', 12, 19, '2026-10-16T00:15:00Z'),
  row(3, '진격의 거인', '#7f8c8d', 'published', 20, 8, '2026-10-16T05:03:00Z'),
  row(24, '귀멸의 칼날', '#a04000', 'preparing', 9, 18, '2026-10-15T13:03:00Z'),
  row(
    25,
    '스파이 패밀리',
    '#1abc9c',
    'preparing',
    8,
    11,
    '2026-10-15T09:40:00Z',
  ),
  row(28, null, null, 'preparing', 4, 9, '2026-10-16T06:30:00Z'),
  row(26, '블루 록', '#f39c12', 'preparing', 3, 9, '2026-10-14T12:10:00Z'),
  row(17, '무직전생', '#6e2c00', 'preparing', 2, 6, '2026-10-13T04:27:00Z'),
  row(4, '체인소 맨', '#c0392b', 'published', 1, 2, '2026-10-12T01:00:00Z'),
  row(
    27,
    '바이올렛 에버가든',
    '#34495e',
    'preparing',
    1,
    4,
    '2026-10-11T23:55:00Z',
  ),
]

function invalidQuery(detail: string) {
  return HttpResponse.json(
    { type: 'invalid-query', title: 'invalid-query', status: 400, detail },
    { status: 400 },
  )
}

function byCount(a: GuideRequestRow, b: GuideRequestRow) {
  return (
    b.totalCount - a.totalCount ||
    b.lastRequestedAt.localeCompare(a.lastRequestedAt)
  )
}

function byRecent(a: GuideRequestRow, b: GuideRequestRow) {
  return b.lastRequestedAt.localeCompare(a.lastRequestedAt)
}

export const guideRequestHandlers: RequestHandler[] = [
  http.get('*/v1/guide-requests', ({ request }) => {
    const url = new URL(request.url)
    const status = url.searchParams.get('status') ?? 'preparing'
    const sort = url.searchParams.get('sort') ?? 'count'

    // 어휘 밖 값을 기본값으로 흘리면 오타가 다른 목록으로 보인다 — 서버와 같이 400이다.
    if (
      !GUIDE_REQUEST_STATUS_FILTERS.includes(status as GuideRequestStatusFilter)
    ) {
      return invalidQuery(`unknown status: ${status}`)
    }
    if (!GUIDE_REQUEST_SORTS.includes(sort as GuideRequestSort)) {
      return invalidQuery(`unknown sort: ${sort}`)
    }

    const items = GUIDE_REQUEST_ROWS.filter(
      (item) => status === 'all' || item.guideStatus === 'preparing',
    ).sort(sort === 'count' ? byCount : byRecent)
    return HttpResponse.json({ items })
  }),
]
