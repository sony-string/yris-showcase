import {
  readStored,
  removeStored,
  writeStored,
  STORAGE_KEYS,
} from '@/lib/storage'

/**
 * 비로그인 읽음 이력 2축의 로컬 정본 (SPEC-FDH-121-progress-fe §2·§3 — 표면 여섯).
 *
 * 로그인 사용자는 서버가 정본이고 이 모듈은 손대지 않는다(ARCH §6 D-6 — 로컬 쓰기는 비로그인
 * 경로에만). 동기화가 끝나거나 로그아웃하면 키가 사라진다.
 */

/** 저장 형식 판. 읽을 때 이 값이 아니면 **마이그레이션 없이 폐기**한다(ARCH §6 D-6). */
export const READING_HISTORY_VERSION = 1

export type EpisodeRef = { season: number; episode: number }

/** 축 항목 — 서버 `POST …/sync` 바디의 축 항목과 같은 모양이다(`updatedAt`만 epoch ms). */
export type AxisEntry = EpisodeRef & { updatedAt: number }

type AxisMap = Record<string, AxisEntry>

/** 제출 본문과 같은 모양. 한 축이 비어도 키는 남는다 — 서버가 두 축 모두 필수로 받는다. */
export interface ReadingHistorySnapshot {
  v: number
  progress: AxisMap
  recentView: AxisMap
}

type Axis = 'progress' | 'recentView'

function emptySnapshot(): ReadingHistorySnapshot {
  return { v: READING_HISTORY_VERSION, progress: {}, recentView: {} }
}

/**
 * 저장분을 읽는다. **판이 다르거나 깨졌으면 이력 없음과 같이 취급한다**(§2 · 케이스 6).
 *
 * 마이그레이션을 시도하지 않는 근거는 ARCH §6 D-6이다 — 출시 전이라 `v` 없이 깔린 데이터가
 * 없으므로, 구형을 살리는 코드는 실행될 일이 없는 채로 영원히 유지 대상이 된다.
 */
function read(): ReadingHistorySnapshot {
  const raw = readStored(STORAGE_KEYS.readingHistory)
  if (!raw) return emptySnapshot()
  try {
    const parsed = JSON.parse(raw) as Partial<ReadingHistorySnapshot>
    if (parsed?.v !== READING_HISTORY_VERSION) return emptySnapshot()
    return {
      v: READING_HISTORY_VERSION,
      progress: parsed.progress ?? {},
      recentView: parsed.recentView ?? {},
    }
  } catch {
    // 깨진 저장분은 이력 없음과 동일 취급 — 착지는 1화 하한으로 떨어진다.
    return emptySnapshot()
  }
}

function write(snapshot: ReadingHistorySnapshot): void {
  writeStored(STORAGE_KEYS.readingHistory, JSON.stringify(snapshot))
}

function record(axis: Axis, animeId: number, ref: EpisodeRef): void {
  const snapshot = read()
  snapshot[axis][String(animeId)] = { ...ref, updatedAt: Date.now() }
  write(snapshot)
}

function isEmpty(snapshot: ReadingHistorySnapshot): boolean {
  return (
    Object.keys(snapshot.progress).length === 0 &&
    Object.keys(snapshot.recentView).length === 0
  )
}

export const readingHistoryAdapter = {
  /**
   * 착지 — 최근 조회, 없으면 진행도. 서버 `reading-history`의 `landing`과 같은 규칙이다.
   * (1화 폴백은 호출자 몫 — 어댑터는 "이력 없음"을 null로 정직하게 알린다.)
   */
  landing(animeId: number): EpisodeRef | null {
    const snapshot = read()
    const entry =
      snapshot.recentView[String(animeId)] ??
      snapshot.progress[String(animeId)] ??
      null
    return entry ? { season: entry.season, episode: entry.episode } : null
  },

  /**
   * 최근 조회 축 단독 읽기 — 진입 발동 판정용(FDH-111 · SPEC-FDH-27-entry §2). `landing`과 달리
   * 진행도 폴백이 없다: 발동 판정의 기준은 최근 조회 축뿐이다.
   */
  recentView(animeId: number): EpisodeRef | null {
    const entry = read().recentView[String(animeId)] ?? null
    return entry ? { season: entry.season, episode: entry.episode } : null
  },

  /** 가이드 조회 성공(200) 콜백 — 비로그인 경로의 자동 갱신(FR-2 · FDH-117 배선). */
  recordRecentView(animeId: number, ref: EpisodeRef): void {
    record('recentView', animeId, ref)
  },

  /** "여기까지 봤어요!" 비로그인 선언 — 서버 통신 없음(FR-1 · FR-5). */
  declareProgress(animeId: number, ref: EpisodeRef): void {
    record('progress', animeId, ref)
  },

  /**
   * 동기화 제출용 스냅샷. 두 축이 모두 비면 `null`이다 — **동기화 모달의 트리거가 이 값**이라
   * "빈 스냅샷을 올린다"와 "모달을 띄우지 않는다"가 한 판정으로 묶인다(§2 · 케이스 10·12).
   *
   * 한 축만 차 있어도 반대 축 키는 `{}`로 남긴다. 서버는 두 축 객체를 모두 필수로 받고,
   * 키가 빠지면 형식 위반 400으로 **전체를 거부**한다(SPEC-FDH-121-progress-be §3.3 · 케이스 26).
   */
  snapshot(): ReadingHistorySnapshot | null {
    const snapshot = read()
    return isEmpty(snapshot) ? null : snapshot
  },

  /** 로그아웃·탈퇴·동기화 종료 정리 — `session.ts`와 동기화 모달이 부른다. */
  clear(): void {
    removeStored(STORAGE_KEYS.readingHistory)
  },
}
