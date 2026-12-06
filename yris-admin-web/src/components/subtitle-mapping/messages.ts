import { ApiError } from '@/lib/fetch-client'
import type { SubtitleMappingStatus } from '@/schemas/subtitle-mapping'

/**
 * 자막 매핑 탭의 화면 문구 (어드민 화면 문자열은 한국어 — PRD §8 가정).
 *
 * 같은 문장이 여러 컴포넌트에 흩어지지 않게 이 파일이 표다(`anime-metadata/messages` 전례).
 */
export const SUBTITLE_MESSAGES = {
  sectionTitle: '자막 매핑',
  sectionDescription:
    '방영 축 회차마다 붙은 자막을 확인하고, 소스가 못 찾은 파일을 https 주소로 직접 매답니다',
  loading: '불러오는 중…',
  emptyAxis:
    '처리된 회차 축이 아직 없습니다 — 파이프라인이 회차를 처리하면 표가 섭니다',
  /** 값 부재는 오류가 아니라 정상 상태다(FR-6 — 계약 §3.6의 빈 문자열 규율). */
  linkAbsent: '링크 없음',
  hintAbsent: '힌트 없음',
  /** 클라이언트 측 검증 ② — 제출하지 않고 행에 보이는 안내(SPEC §2). */
  httpsRequired: 'https:// 로 시작하는 절대 주소만 매달 수 있습니다',
  /** 503·네트워크 실패 — 재시도가 복구다(ARCH §5). */
  upstreamUnavailable: '일시 장애입니다 — 잠시 후 다시 시도하세요',
  mapFailed: '매핑에 실패했습니다',
  urlPlaceholder: 'https://…',
  map: '매핑',
  remap: '재매핑',
  paginationLabel: '자막 매핑 목록 페이지',
} as const

/** 유래·상태 배지 — 서버가 판정해 내린 값을 그대로 옮긴다. 화면이 표면을 대조해 만들지 않는다(ARCH D-1). */
export const STATUS_LABELS: Record<SubtitleMappingStatus, string> = {
  auto: '자동',
  manual: '수기',
  none: '없음',
  absence_suspected: '부재 의심',
}

/** 머리 요약 — 소스·미매핑/축 크기(SPEC §3 컴포넌트 계약). */
export function formatSummary(
  source: string | null,
  unmappedCount: number,
  axisSize: number,
) {
  const counts = `미매핑 ${unmappedCount}건 / 전체 ${axisSize}화`
  return source === null ? counts : `소스 ${source} · ${counts}`
}

/** 부재 의심 행의 한 줄 — 후보 수·사유. 사유가 빈 문자열이면 그 조각은 생략한다(정상 상태). */
export function formatAbsence(candidateCount: number, marker: string) {
  const base = `후보 ${candidateCount}건`
  return marker === '' ? base : `${base} · ${marker}`
}

/** 대표 외 파일 표기 — `fileCount` 2 이상이면 「+n」(SPEC §2). */
export function formatExtraFiles(fileCount: number) {
  return `+${fileCount - 1}`
}

/**
 * 매핑 실패 안내 — 분기는 `ApiError.type` 슬러그 하나다(HTTP 상태·`detail`로 갈지 않는다).
 *
 * 계약 거부만 예외적으로 `detail` **원문**을 그대로 보인다 — 슬러그 하나가 거부 갈래 전부를
 * 덮으므로 사유는 `detail`이 나르고, 그 사유가 이미 한국어 원문이다(SPEC-FDH-142-api §3 —
 * 「detail은 진단용 영문」 규약과 다른 점을 그 계약이 명시로 확정했다). 자르지 않는다 —
 * 사유 절단은 조용한 성공의 사촌이다(FR-5).
 */
export function describeMapFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.type === 'contract-rejected') {
      const detail = error.body?.detail
      return typeof detail === 'string' && detail !== ''
        ? detail
        : SUBTITLE_MESSAGES.mapFailed
    }
    if (error.type === 'upstream-unavailable') {
      return SUBTITLE_MESSAGES.upstreamUnavailable
    }
    return SUBTITLE_MESSAGES.mapFailed
  }
  // ApiError가 아니면 네트워크 실패다 — 503과 같은 「지금 안 된다」로 다룬다(SPEC §2).
  return SUBTITLE_MESSAGES.upstreamUnavailable
}
