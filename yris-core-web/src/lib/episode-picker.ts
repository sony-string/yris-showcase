// 회차 선택 모달의 결합면 — 구현체는 EpisodePickerHost(FDH-100)가 앱 셸에서 등록한다.
// 소비자는 이 포트만 알고, 선택의 소비는 정규형 URL로의 navigate 하나다(ARCH-FDH-7 §6 LD-3).
// 등록 전(셸 밖 렌더·테스트 격리)에는 null이라, 진입은 착지 리다이렉트로 폴백한다
// (SPEC-FDH-27-entry E-b) — 하드 게이트가 아니다.
import type { EpisodeDialogFrom } from '@/lib/analytics'
import type { EpisodeRef } from '@/lib/reading-history'

/**
 * 모달을 여는 데 필요한 작품 컨텍스트(SPEC-FDH-26-episode-dialog ED-h) — 시안이 커버·작품
 * 제목을 그리는데 회차 목록 API엔 작품 메타가 없어 호출자가 준다(전 소비처가 이미 보유).
 * `current`는 초기 선택 문맥(케이스 #10) — 최근 조회 판정값 또는 1화 하한.
 */
export type EpisodePickerRequest = {
  animeId: number
  title: string
  /** 커버가 아직 없는 작품이면 null — 모달 커버 칸이 자리표시를 그린다. */
  coverAssetUrl: string | null
  current: EpisodeRef
  /** 창을 연 곳 — 방문 분석이 가이드를 보기 전과 보는 중을 가르는 데 쓴다. */
  openFrom: EpisodeDialogFrom
}

/**
 * 모달의 선택 결과 — 고른 회차와 고른 방법(폼 CTA = `list`, 회차 추론 후보 = `finder`). 고른 방법은
 * 소비자가 가이드로 이동할 때 진입 경로로 넘긴다.
 */
export type EpisodePickerResult = EpisodeRef & { method: 'list' | 'finder' }

export type EpisodePicker = {
  /** 모달을 열고 선택 결과를 돌려준다 — 확정이면 그 회차와 고른 방법, 취소(닫기·ESC·백드롭)면 null. */
  open(request: EpisodePickerRequest): Promise<EpisodePickerResult | null>
}

let picker: EpisodePicker | null = null
const listeners = new Set<() => void>()

export function setEpisodePicker(next: EpisodePicker | null): void {
  picker = next
  listeners.forEach((listener) => listener())
}

export function getEpisodePicker(): EpisodePicker | null {
  return picker
}

/**
 * `useSyncExternalStore`용 구독 — 등록은 호스트의 effect(렌더 후)라, 렌더 중 `getEpisodePicker()`
 * 직독만으로는 첫 화면의 트리거가 등록을 놓친다(스테일). 트리거 노출을 등록 여부로 가르는
 * 컴포넌트는 이 구독으로 읽어야 등록·해제가 화면에 반영된다.
 */
export function subscribeEpisodePicker(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}
