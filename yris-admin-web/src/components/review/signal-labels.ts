/**
 * 위험 신호의 검수자 어휘.
 *
 * 파이프라인 내부 용어(하네스·폴백)를 화면에 내지 않는다. 순서도 여기 고정 배열이 정본이라
 * 응답 객체의 키 순서에 끌려다니지 않고, 계약이 신호를 늘리면 모르는 키가 목록 뒤에 문자열
 * 그대로 붙어 항목이 죽지 않는다.
 */
export const SIGNAL_ORDER = [
  'forwardBleed',
  'harness',
  'enrichedAuto',
  'nameAuto',
  'maskingFallback',
  'isolation',
] as const

const SIGNAL_LABELS: Record<string, string> = {
  forwardBleed: '미래 내용 누출 의심',
  harness: '번역·요약 품질 지적',
  enrichedAuto: '자동 보강 반영',
  nameAuto: '임시 이름 표기',
  maskingFallback: '이름 가림 대체 표기',
  isolation: '격리(산출 불량)',
}

export function describeSignal(signalKey: string) {
  return SIGNAL_LABELS[signalKey] ?? signalKey
}

/** 켜진 신호 키를 표시 순서로 — 아는 6종이 먼저, 모르는 키는 받은 순서 그대로 뒤에. */
export function orderSignalKeys(signals: Record<string, boolean>): string[] {
  const raised = Object.keys(signals).filter((key) => signals[key])
  const known = SIGNAL_ORDER.filter((key) => raised.includes(key))
  return [
    ...known,
    ...raised.filter(
      (key) => !SIGNAL_ORDER.includes(key as (typeof SIGNAL_ORDER)[number]),
    ),
  ]
}

/** 사람이 풀어야 하는 신호 — 확인 체크로 넘길 수 없다(검역·격리). */
export function requiresHumanResolution(signalKey: string) {
  return signalKey === 'forwardBleed' || signalKey === 'isolation'
}

/** 하네스 사유 코드의 검수자 어휘 — 계약 7종. 모르는 코드는 원문 그대로. */
const HARNESS_REASON_LABELS: Record<string, string> = {
  repaired: '자동 수리안을 채택해 본문을 고쳤다',
  k_reached: '재생성 라운드 상한에 닿아 멈췄다',
  no_progress: '수리를 시도했지만 개선되지 않아 중단했다',
  delta_marker: '원천(delta층) 하네스 표식에서 온 신호다',
  fragment_advisory: '회차 요약 조각 수가 권고 범위 밖이다',
  inherited: '앞 판의 하네스 신호를 승계했다',
  judge_absent: '심판 판정이 없다',
}

export function describeHarnessReason(code: string) {
  return HARNESS_REASON_LABELS[code] ?? code
}

/**
 * 품질 채점 정지 사유 — 품질 축 전용 어휘 5종. 계약의 다른 층(후보층 하네스)은 어휘가 달라
 * 이 사전을 공용으로 쓰면 안 된다. 모르는 값은 원문 그대로.
 */
const QUALITY_STOP_REASON_LABELS: Record<string, string> = {
  pass: '채점 통과',
  k_reached: '재생성 라운드 상한 도달',
  no_progress: '재수리해도 나아지지 않아 중단',
  judge_unavailable: '자동 심판이 판정을 내지 못함',
  unrepairable: '고칠 수단이 없는 지적이라 중단',
}

export function describeQualityStopReason(code: string) {
  return QUALITY_STOP_REASON_LABELS[code] ?? code
}

/** 격리 갈래 — 계약 사유 코드 4종. 갈래마다 어드민이 할 일이 다르다. 모르는 코드는 원문 그대로. */
const ISOLATION_CODE_LABELS: Record<string, string> = {
  schema_reject: '게시본 규격 불합격 — 본문 미게시',
  overlay_schema_reject: '필러 회차 배지 산출 문제 — 본문은 온전',
  oversize_400kb: '용량 상한(400KB) 초과',
  translation_fail: '번역 산출 검증 실패',
}

export function describeIsolationCode(code: string) {
  return ISOLATION_CODE_LABELS[code] ?? code
}
