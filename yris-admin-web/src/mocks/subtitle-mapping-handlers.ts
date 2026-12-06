import { HttpResponse, http } from 'msw'
import type { RequestHandler } from 'msw'
import type {
  SubtitleMappingList,
  SubtitleMappingRow,
} from '@/schemas/subtitle-mapping'

/**
 * 자막 매핑 목 (SPEC-FDH-142-web §6 · 계약 정본은 SPEC-FDH-142-api §3).
 *
 * **목이 곧 계약 예시다** — 행 상태 4종이 한 응답에 다 들어 있는 것은 그 값마다 화면이 달라야
 * 하기 때문이다. PUT은 목 안의 값을 실제로 고친다 — 재조회가 낙관적 업데이트를 대신하는 구조라,
 * 목이 값을 안 고치면 dev·e2e에서 그 구조가 검증되지 않는다.
 *
 * PUT의 거부 판정은 계약(마이그레이션 0130)의 갈래를 그대로 옮긴다 — 빈 주소·https 아님·축 밖
 * 회차. `detail`이 한국어 사유 원문인 것도 그 계약의 규약이다(화면이 이 원문을 행에 그대로 보인다).
 */

/** 축 크기 — 20행 한 쪽을 넘겨야 쪽 나누기를 dev에서 눈으로 볼 수 있다. */
const AXIS_SIZE = 25

function problem(status: number, type: string, detail: string) {
  return HttpResponse.json({ type, title: type, status, detail }, { status })
}

function autoRow(episodeOrdinal: number, fileCount = 1): SubtitleMappingRow {
  return {
    episodeOrdinal,
    status: 'auto',
    file: `one-piece-${String(episodeOrdinal).padStart(2, '0')}.ja.srt`,
    fileUrl: null,
    entry: 'ONE PIECE',
    entryUrl: 'https://subs.example/entry/1001',
    fileCount,
    absence: null,
  }
}

function emptyRow(episodeOrdinal: number): SubtitleMappingRow {
  return {
    episodeOrdinal,
    status: 'none',
    file: null,
    fileUrl: null,
    entry: null,
    entryUrl: null,
    fileCount: 0,
    absence: null,
  }
}

/** 수기 행 — 계약이 회차 고정 합성 키를 엔트리 자리에 싣고 파일명은 빈 문자열이다(SPEC-api §2). */
function manualRow(
  episodeOrdinal: number,
  fileUrl: string,
): SubtitleMappingRow {
  return {
    episodeOrdinal,
    status: 'manual',
    file: '',
    fileUrl,
    entry: `manual:${episodeOrdinal}`,
    entryUrl: null,
    fileCount: 1,
    absence: null,
  }
}

function createRows(): SubtitleMappingRow[] {
  const rows = Array.from({ length: AXIS_SIZE }, (_, index) =>
    index < 10 ? autoRow(index + 1) : emptyRow(index + 1),
  )
  rows[1] = emptyRow(2)
  rows[2] = manualRow(
    3,
    'https://subs.example/entry/1001/files/one-piece-03.ja.srt',
  )
  rows[3] = autoRow(4, 3)
  rows[4] = {
    ...emptyRow(5),
    status: 'absence_suspected',
    absence: {
      candidateCount: 2,
      marker: '배정 자막 0건',
      sourceEntry: 'ONE PIECE',
      sourceEntryUrl: 'https://subs.example/entry/1001',
    },
  }
  return rows
}

let rows = createRows()

/** 각 테스트가 손댄 상태를 되돌린다 — dev에는 초기 상태가 곧 예시다. */
export function resetSubtitleMappingMocks() {
  rows = createRows()
}

function toList(): SubtitleMappingList {
  return {
    source: 'subs',
    axisSize: rows.length,
    unmappedCount: rows.filter(
      (row) => row.status === 'none' || row.status === 'absence_suspected',
    ).length,
    rows,
  }
}

export const subtitleMappingHandlers: RequestHandler[] = [
  http.get('*/v1/anime/:animeId/subtitle-mappings', ({ params }) => {
    // 등록됐으나 미처리(잡 이력 없음 — 대시보드 목 31과 정합) → 오류 아닌 빈 축(US-1.8) 재현.
    if (params.animeId === '31') {
      return HttpResponse.json({
        source: null,
        axisSize: 0,
        unmappedCount: 0,
        rows: [],
      })
    }
    // 조회 장애 재현 — 영역 오류·재시도(케이스 12)를 dev에서 볼 자리. 41은 실패 작품 서사와 맞다.
    if (params.animeId === '41') {
      return problem(503, 'upstream-unavailable', 'guide_gen unreachable')
    }
    return HttpResponse.json(toList())
  }),

  http.put(
    '*/v1/anime/:animeId/subtitle-mappings/:episodeOrdinal',
    async ({ request, params }) => {
      const body = (await request.json()) as { fileUrl?: unknown }
      const fileUrl =
        typeof body.fileUrl === 'string' ? body.fileUrl.trim() : ''
      const ordinal = Number(params.episodeOrdinal)

      // dev 재현 손잡이 — 화면 선차단(https 강제)을 통과하는 주소로 거부·장애를 일으킨다(SPEC §7 6).
      if (fileUrl.includes('#dev-contract-rejected')) {
        return problem(409, 'contract-rejected', `축에 없는 회차다: ${ordinal}`)
      }
      if (fileUrl.includes('#dev-upstream-unavailable')) {
        return problem(503, 'upstream-unavailable', 'guide_gen unreachable')
      }

      if (fileUrl === '') {
        return problem(
          409,
          'contract-rejected',
          '자막 파일 주소가 비었다(계약 검증)',
        )
      }
      if (!fileUrl.startsWith('https://')) {
        return problem(
          409,
          'contract-rejected',
          `자막 파일 주소는 https 절대 주소다: ${fileUrl}`,
        )
      }
      const index = rows.findIndex((row) => row.episodeOrdinal === ordinal)
      if (index === -1) {
        return problem(409, 'contract-rejected', `축에 없는 회차다: ${ordinal}`)
      }

      // 즉시 쓰기 — 수기 행이 서고 미확정 부재 후보가 걷힌다(계약 §4.7).
      rows[index] = manualRow(ordinal, fileUrl)
      return new HttpResponse(null, { status: 200 })
    },
  ),
]
