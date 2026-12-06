/**
 * 사실 목록 화면 문구. 스펙의 문구 표가 원천이고, 코드에서는 이 파일이 그 표다 — 같은 문장이
 * 여러 컴포넌트에 흩어지면 표와 어긋난 사본이 남는다.
 */
export const FACT_LIST_MESSAGES = {
  pageTitle: '원천 사실 목록',
  backToViews: '← 블록 뷰',
  loading: '사실을 불러오는 중',
  loadingShort: '불러오는 중',
  emptyAll: '이 작품에는 아직 원천 사실이 없습니다',
  emptyFiltered: '조건에 맞는 사실이 없습니다',
  emptySubject:
    '주소의 대상을 찾지 못했습니다 — 지워졌거나 다른 대상으로 합쳐졌을 수 있습니다',
  clearFilter: '필터 지우기',
  clearSubject: '대상 필터 풀기',
  invalidQuery: '주소의 조건을 읽을 수 없습니다',
  loadMore: '대상 더 불러오기',
  expandAll: '모두 펼치기',
  collapseAll: '모두 접기',
  bulkToggleArea: '대상 묶음 한꺼번에 펼치기·접기',
  lastSubject: '마지막 대상입니다',
  listArea: '사실 목록',
  nextPageArea: '사실 목록 이어 불러오기',
  rulesFailed:
    '필드 이름표를 불러오지 못했습니다 — 원래 필드 이름으로 보입니다',
  filterRegion: '사실 필터',
  filterAll: '전체',
  episodeFilter: '회차',
  episodeFilterHint: '비우면 전체',
  blockFilter: '블록',
  riskFilter: '위험',
  riskGroup: '위험 표시',
  hasRisk: '위험',
  unusedChatbotReads: '현재 뷰 미노출 — 챗봇은 읽음',
  usageUnrecorded: '출처 기록 없음',
  adminEdited: '사람 수정본',
  usageLoadFailed: '쓰인 뷰를 불러오지 못했습니다',
  evidenceLoadFailed: '근거를 불러오지 못했습니다',
  evidenceNone: '근거 기록 없음',
  evidencePreCorrection: '고치기 전 값의 근거',
  evidenceSourceChanged: '원천이 바뀌어 근거 문장이 어긋났을 수 있음',
  evidenceUntrusted: '추출 판 기록이 없어 근거 문장을 확인할 수 없음',
  evidenceSynopsisReplaced: '줄거리 판이 바뀜 — 추출 당시 판의 문장',
  evidenceTrusted: '추출 판 기록 전 사실 — 지금 문장 기준',
  evidenceEnrichmentChanged: '원천 판이 바뀌었을 수 있음',
  evidenceRefFacts: '이어진 자막 사실',
  evidenceFactChanged: '사실이 그사이 바뀌었습니다 — 목록을 새로 읽으세요',
  wikiRecorded: '추출 당시 위키 개정본',
  wikiCurrent: '지금 위키 문서',
  wikiDocument: '위키 문서',
  digestFailed: '소화 실패 — 취소 필요',
  mine: '내 명령',
  cancelTitle: '명령 취소',
  cancelDescription:
    '대기 중인 원천 사실 명령을 거둡니다 — 사유는 필수 입력이며 활동 기록에 남습니다.',
  cancelDone: '명령을 취소했습니다',
}

/** 위험 필터 이름표 — 「위험 표시 있음」은 채점 전·채점 정보 없음을 넣지 않는다. */
export const RISK_FILTER_LABELS: Record<string, string> = {
  flagged: '위험 표시 있음(미래 누출·환각·채점 미완)',
  forward_bleed: '미래 회차 누출 의심',
  hallucination: '환각 의심',
  scoring_incomplete: '채점 미완',
  not_scored: '채점 전',
  unknown: '채점 정보 없음',
}

export function songsHiddenNotice(count: number) {
  return `곡 목록에서 수집된 삽입곡 사실 ${count}건은 여기 보이지 않습니다 — 삽입곡 링크 탭에서 고칩니다`
}

export function subjectChipLabel(name: string) {
  return `대상: ${name} ×`
}

export function usageSummary(
  viewCount: number,
  firstBoundary: number | null,
  useKinds: string,
) {
  const boundary = firstBoundary === null ? '' : ` · 첫 경계 ${firstBoundary}화`
  return `뷰 ${viewCount}개${boundary}${useKinds ? ` · ${useKinds}` : ''}`
}

export function usageUnknownSummary(count: number) {
  return `쓰인 뷰 알 수 없음 — 출처 기록 없는 뷰 ${count}개`
}

/** 쓰기 실패 뒤 창이 할 일 — 닫기(입력 버림)·머물기·1단계로. */
export type FactFailureEffect = 'close' | 'stay' | 'back'

export interface FactCommandFailure {
  message: string
  effect: FactFailureEffect
  /** 그 대상을 다시 받아 끼우는가. */
  refreshesSubject: boolean
  /** 필드 규칙도 다시 읽는가. */
  refreshesRules: boolean
}

/**
 * 고치기·지우기 실패 문구 — 슬러그(`ApiError.type`)만으로 가른다(상태 코드를 보지 않는다).
 * 모르는 슬러그·5xx는 일반 실패 문구다.
 */
export function describeFactCommandFailure(
  type: string | null,
  op: 'correct' | 'remove',
): FactCommandFailure {
  const result = (
    message: string,
    effect: FactFailureEffect,
    refreshesSubject = false,
    refreshesRules = false,
  ) => ({ message, effect, refreshesSubject, refreshesRules })

  switch (type) {
    case 'fact-not-found':
      return result(
        '사실이 그사이 바뀌어 저장하지 않았습니다 — 다시 불러왔으니 확인한 뒤 다시 고치세요',
        'close',
        true,
      )
    case 'fact-ambiguous':
      return result(
        '같은 대상 키 사실이 이 회차에 둘 이상이라 고치기·회차/항목 지우기를 받을 수 없습니다 — 「이 대상 전체」로만 지울 수 있습니다',
        'stay',
        true,
      )
    case 'field-not-editable':
      return op === 'correct'
        ? result(
            '고칠 수 없는 필드나 목록 밖 값이 있습니다 — 필드 규칙을 다시 불러왔습니다',
            'stay',
            true,
            true,
          )
        : result(
            '이 대상에 곡 목록에서 수집된 삽입곡 사실이 있어 지울 수 없습니다 — 삽입곡 링크 탭에서 다루세요',
            'stay',
          )
    case 'item-removal-below-bound':
      return result(
        '이 항목을 지우면 사실이 비게 됩니다 — 「이 회차 사실 전체」나 「이 대상 전체」로 지우세요',
        'back',
        true,
      )
    case 'invalid-request':
      return result(
        '저장하지 못했습니다 — 값은 영어만 받습니다. 한글이 없는데도 계속되면 새로고침하세요',
        'stay',
      )
    default:
      return result(
        op === 'correct' ? '저장하지 못했습니다' : '지우지 못했습니다',
        'stay',
      )
  }
}

/** 쓰기 성공 알림 — 서버의 `replaced`가 정답이다. 되돌림(적재 0·대신 있음)은 따로 말한다. */
export function factCommandResultNotice(result: {
  commandIds: readonly string[]
  replaced: readonly { mine: boolean }[]
}) {
  if (result.commandIds.length === 0 && result.replaced.length > 0) {
    return `되돌렸습니다 — 대기 명령 ${result.replaced.length}건을 거두었습니다`
  }
  const others = result.replaced.filter((command) => !command.mine).length
  const base = `명령 ${result.commandIds.length}건을 올렸습니다 — 「사실만 반영」 또는 다음 반영 실행에서 처리됩니다`
  return others > 0
    ? `${base} · 다른 어드민 명령 ${others}건을 대신했습니다`
    : base
}
