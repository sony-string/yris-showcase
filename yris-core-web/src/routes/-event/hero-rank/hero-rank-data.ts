/**
 * 「히어로 협회 등급 판정」 규칙 — 체력 시험 넷(펀치 측정·반응 속도·멀리뛰기·반복옆뛰기)과 필기 다섯 문항의 점수,
 * 등급·순위, 히어로 이름, 공유 주소 값. 화면 없이 계산만 하는 곳이라 테스트가 여기를 직접 본다.
 *
 * 배점은 100점 만점이다 — 펀치 20 · 반응 20 · 멀리뛰기 15 · 반복옆뛰기 15 · 필기 30. 보통 사람이 C급 언저리에,
 * 잘하면 B·A급에 닿고, S급은 드물게 나오도록 맞췄다.
 */

export const PHYSICAL_TESTS = ['punch', 'reaction', 'jump', 'side'] as const
export type PhysicalTest = (typeof PHYSICAL_TESTS)[number]

export const MAX_POINTS: Record<PhysicalTest | 'written', number> = {
  punch: 20,
  reaction: 20,
  jump: 15,
  side: 15,
  written: 30,
}

/** 펀치 측정·반복옆뛰기의 시간. */
export const MASH_DURATION_MS = 10_000
/** 반응 속도는 세 번 재서 평균을 낸다. */
export const REACTION_ROUNDS = 3
/** 너무 일찍 누르면 그 회차는 이 값으로 친다(실격). */
export const REACTION_FALSE_START_MS = 1000
/** 멀리뛰기는 두 번 뛰어 더 멀리 뛴 쪽을 쓴다. */
export const JUMP_TRIES = 2
export const WRITTEN_COUNT = 5

function clamp01(value: number): number {
  return Math.min(1, Math.max(0, value))
}

function round1(value: number): number {
  return Math.round(value * 10) / 10
}

/** 펀치 측정 — 10초 연타 횟수. 20회까지는 0점, 90회면 만점. */
export function punchPoints(hits: number): number {
  return round1(clamp01((hits - 20) / 70) * MAX_POINTS.punch)
}

/** 반응 속도 — 평균 반응 시간(ms). 200ms 이하면 만점, 600ms 이상이면 0점. */
export function reactionPoints(averageMs: number): number {
  return round1(clamp01((600 - averageMs) / 400) * MAX_POINTS.reaction)
}

/**
 * 멀리뛰기 — 오가는 표시를 멈춘 자리(0~1, 0.5가 한가운데). 한가운데에 가까울수록 정확도가 1에 가깝다.
 */
export function jumpAccuracy(position: number): number {
  return clamp01(1 - Math.abs(position - 0.5) / 0.5)
}

/** 멀리뛰기 거리(m) — 정확도 0이면 1.2m, 1이면 3.2m. 화면에 보여 주는 값이다. */
export function jumpMeters(accuracy: number): number {
  return round1(1.2 + accuracy * 2)
}

/** 두 번 뛴 거리의 합(m) — 멀리뛰기 기록으로 보여 주는 값이다. */
export function jumpTotalMeters(accuracies: readonly number[]): number {
  return round1(
    accuracies.reduce((total, accuracy) => total + jumpMeters(accuracy), 0),
  )
}

/** 멀리뛰기 0점 기준 — 두 번 다 양 끝에서 멈춘 합계(1.2m × 2). */
const JUMP_ZERO_METERS = 2.4
/** 멀리뛰기 만점 기준 — 두 번 합계가 이만큼이면 만점이다(둘 다 정가운데인 6.4m까지 가지 않아도 된다). */
export const JUMP_FULL_METERS = 6

/**
 * 멀리뛰기 점수 — 두 번 뛴 거리의 합(화면에 보이는 0.1m 단위 값)으로 매긴다. 2.4m면 0점, 6.0m 이상이면 만점이고
 * 사이는 비례한다. 더 빠른 두 번째 도전도 합계에 그대로 들어가서, 첫 번에 잘 뛰었어도 두 번째까지 집중해야 한다.
 */
export function jumpPoints(accuracies: readonly number[]): number {
  const ratio =
    (jumpTotalMeters(accuracies) - JUMP_ZERO_METERS) /
    (JUMP_FULL_METERS - JUMP_ZERO_METERS)
  return round1(clamp01(ratio) * MAX_POINTS.jump)
}

/** 반복옆뛰기 — 10초 동안 왼쪽·오른쪽을 번갈아 누른 횟수. 15회까지는 0점, 100회면 만점. */
export function sidePoints(steps: number): number {
  return round1(clamp01((steps - 15) / 85) * MAX_POINTS.side)
}

/**
 * 반복옆뛰기 한 번 누름을 셀지 — 직전과 다른 방향일 때만 한 번이다(같은 쪽을 거듭 누르면 세지 않는다).
 */
export function isAlternateStep(
  previous: 'left' | 'right' | null,
  next: 'left' | 'right',
): boolean {
  return previous !== next
}

export function writtenPoints(correct: number): number {
  return (correct / WRITTEN_COUNT) * MAX_POINTS.written
}

export interface ExamScores {
  punch: number
  reaction: number
  jump: number
  side: number
  written: number
}

export function totalPoints(scores: ExamScores): number {
  return round1(
    scores.punch + scores.reaction + scores.jump + scores.side + scores.written,
  )
}

export type Grade = 'S' | 'A' | 'B' | 'C' | 'fail'

interface GradeBand {
  grade: Exclude<Grade, 'fail'>
  min: number
  max: number
  /** 그 등급의 인원 — 순위는 이 안에서 점수로 매긴다. */
  headcount: number
}

const GRADE_BANDS: readonly GradeBand[] = [
  { grade: 'S', min: 95, max: 100, headcount: 17 },
  { grade: 'A', min: 85, max: 94.9, headcount: 40 },
  { grade: 'B', min: 75, max: 84.9, headcount: 100 },
  { grade: 'C', min: 70, max: 74.9, headcount: 400 },
]

export function gradeOf(total: number): Grade {
  return GRADE_BANDS.find((band) => total >= band.min)?.grade ?? 'fail'
}

/** 등급 안의 순위 — 등급 최저점이면 맨 끝(인원 수), 최고점이면 1위. 불합격은 순위가 없다. */
export function rankOf(total: number): number | null {
  const band = GRADE_BANDS.find((entry) => total >= entry.min)
  if (band === undefined) return null
  const ratio = clamp01((total - band.min) / (band.max - band.min))
  return Math.max(1, Math.round(band.headcount - ratio * (band.headcount - 1)))
}

/** 넷 다 고르면(가장 잘한 것과 못한 것의 차이가 이보다 작으면) 특기·보완 과제를 따로 꼽지 않는다. */
const EVEN_GAP = 0.08

/** 회원증의 특기·보완 과제 — 체력 시험 넷 중 만점 대비 가장 잘한 것과 가장 못한 것. */
export interface Strengths {
  best: PhysicalTest
  worst: PhysicalTest
}

/** 체력 시험 넷의 성적(만점 대비 비율)으로 특기·보완 과제를 고른다. 넷이 고르면 `null`이다. */
export function strengthsOf(scores: ExamScores): Strengths | null {
  const sorted = PHYSICAL_TESTS.map((test) => ({
    test,
    ratio: scores[test] / MAX_POINTS[test],
  })).sort((a, b) => b.ratio - a.ratio)
  const best = sorted[0]
  const worst = sorted[sorted.length - 1]
  if (best.ratio - worst.ratio < EVEN_GAP) return null
  return { best: best.test, worst: worst.test }
}

/** 원작의 재해 레벨 — 낮은 것부터. */
export const DISASTER_LEVELS = [
  'wolf',
  'tiger',
  'demon',
  'dragon',
  'god',
] as const
export type DisasterLevel = (typeof DISASTER_LEVELS)[number]

/** 등급마다 혼자 맡길 수 있는 재해 레벨(C급 늑대 ~ S급 용). 불합격은 없다. 「신」은 아무 등급에도 주지 않는다. */
const GRADE_DISASTER: Record<Exclude<Grade, 'fail'>, DisasterLevel> = {
  C: 'wolf',
  B: 'tiger',
  A: 'demon',
  S: 'dragon',
}

export function disasterLevelOf(grade: Grade): DisasterLevel | null {
  return grade === 'fail' ? null : GRADE_DISASTER[grade]
}

/** 원작에서 사이타마가 받은 입회 시험 총점 — 체력은 만점, 필기가 겨우 통과라 C급으로 시작했다. */
export const SAITAMA_TOTAL = 71

/** 회원 번호 — 등급 글자와 등급 안 순위 네 자리(`C-0050`). 불합격은 번호가 없다. */
export function memberNumberOf(total: number): string | null {
  const grade = gradeOf(total)
  const rank = rankOf(total)
  if (grade === 'fail' || rank === null) return null
  return `${grade}-${String(rank).padStart(4, '0')}`
}

/** 공유 주소의 결과 값 — 총점(0~100)을 10배 한 정수. 받은 사람의 화면에 친구 결과로 뜬다. */
export interface SharedResult {
  score: number
}

export function toSharedScore(total: number): number {
  return Math.round(total * 10)
}

export function fromSharedScore(shared: number): number {
  return shared / 10
}

export interface WrittenQuestion {
  id: string
  /** 문제 상황. */
  prompt: string
  /** 선택지 넷 — 첫 번째가 정답이다(화면은 섞어서 보여 준다). */
  options: readonly [string, string, string, string]
  /** 정답 해설 한 줄. */
  explain: string
}

/**
 * 필기 문제 은행 — 판마다 다섯 개를 뽑는다. 히어로가 실제로 마주칠 법한 상황 판단을 묻고, 웃긴 오답을 섞었다.
 * 작품의 초반 설정(히어로 협회·재해 레벨·매일의 단련·특가 세일)만 소재로 쓰고, 인물 대사·전개는 가져오지 않는다.
 */
export const WRITTEN_BANK: readonly WrittenQuestion[] = [
  {
    id: 'subway',
    prompt:
      '출근길 지하철에 거대한 게 모양 괴인이 나타났다. 히어로가 가장 먼저 할 일은?',
    options: [
      '시민 대피를 돕고 협회에 신고한다',
      '사진부터 찍어서 SNS에 올린다',
      '일단 정면으로 들이받는다',
      '다음 역에서 조용히 내린다',
    ],
    explain: '히어로의 첫 임무는 시민의 안전이에요.',
  },
  {
    id: 'level-demon',
    prompt: '재해 레벨 「귀」 경보가 울렸다. 당신은 갓 합격한 C급 히어로다.',
    options: [
      '상위 히어로가 올 때까지 시민 대피와 시간 끌기를 맡는다',
      '혼자 해치워서 단번에 승급을 노린다',
      '경보가 오보일 거라 믿고 잠을 잔다',
      '협회에 전화해 내 등급부터 올려 달라고 한다',
    ],
    explain:
      '감당할 수 없는 재해에는 자기 몫을 하며 지원을 기다리는 게 맞아요.',
  },
  {
    id: 'collapse',
    prompt: '괴인을 쓰러뜨렸는데 싸우다 주변 건물이 무너졌다.',
    options: [
      '부상자를 살피고 피해를 협회에 알린다',
      '아무도 못 봤으니 그냥 떠난다',
      '전부 괴인 탓이라고 SNS에 해명글을 올린다',
      '무너진 건물값을 괴인에게 청구한다',
    ],
    explain: '이긴 뒤의 수습까지가 히어로의 일이에요.',
  },
  {
    id: 'ally',
    prompt: '동료 히어로가 위기다. 상대는 내 실력으로는 이길 수 없는 괴인이다.',
    options: [
      '동료를 데리고 물러나며 지원을 부른다',
      '동료를 두고 먼저 도망친다',
      '멀리서 동료가 이기기를 응원한다',
      '괴인에게 협상을 제안한다',
    ],
    explain: '무모한 싸움보다 모두 살아남는 쪽이 먼저예요.',
  },
  {
    id: 'training',
    prompt:
      '매일 팔굽혀펴기·윗몸일으키기·스쿼트·달리기를 하기로 했다. 이 단련의 핵심은?',
    options: [
      '하루도 거르지 않고 매일 하기',
      '주말에 일주일 치를 몰아서 하기',
      '에어컨을 세게 틀고 하기',
      '누가 볼 때만 열심히 하기',
    ],
    explain: '대단한 비법보다 매일 꾸준히 하는 게 제일 무서워요.',
  },
  {
    id: 'complaint',
    prompt: '시민이 「히어로가 늦게 와서 피해가 커졌다」고 항의한다.',
    options: [
      '사과하고 다음엔 더 빨리 오겠다고 말한다',
      '못 들은 척 지나간다',
      '그 자리에서 말싸움을 한다',
      '내 등급이 낮아서 그렇다고 탓한다',
    ],
    explain: '히어로는 시민의 신뢰로 움직여요.',
  },
  {
    id: 'deal',
    prompt:
      '괴인이 「나를 이기면 지구 정복을 포기하겠다. 일대일로 붙자」고 한다.',
    options: [
      '주변 시민부터 대피시킨 뒤 싸운다',
      '약속을 믿고 그 자리에서 바로 붙는다',
      '정복당한 뒤의 생활을 미리 알아본다',
      '결투 대신 가위바위보를 제안한다',
    ],
    explain: '괴인의 약속보다 주변 사람의 안전이 먼저예요.',
  },
  {
    id: 'sale',
    prompt: '오늘 마트 특가 세일 시간과 괴인 출현 시간이 겹쳤다.',
    options: [
      '괴인부터 처리하고 세일은 남아 있길 빈다',
      '세일부터 다녀온 뒤 괴인을 찾아간다',
      '괴인을 데리고 마트에 간다',
      '세일이 끝날 때까지 괴인에게 기다려 달라고 한다',
    ],
    explain: '세일은 다음 주에도 있어요. 아마도요.',
  },
  {
    id: 'kid',
    prompt: '괴인과 싸우는 중에 길을 잃은 아이가 울고 있다.',
    options: [
      '아이를 먼저 안전한 곳에 데려다 놓는다',
      '싸움이 끝날 때까지 울게 둔다',
      '아이에게 응원을 부탁한다',
      '아이를 방패로 쓴다는 생각은… 절대 안 한다(그래서 아무것도 안 한다)',
    ],
    explain: '눈앞의 시민 한 명이 싸움보다 먼저예요.',
  },
  {
    id: 'fame',
    prompt: '활약이 기사에 났는데, 사진 속 내 얼굴이 엄청 못생기게 나왔다.',
    options: [
      '신경 쓰지 않고 오늘도 순찰을 나간다',
      '신문사에 쳐들어가 사진을 바꾸라고 한다',
      '못생긴 사진이 퍼지지 않게 신문을 전부 사들인다',
      '히어로를 그만둔다',
    ],
    explain: '히어로는 얼굴이 아니라 활약으로 기억돼요.',
  },
]

/** 0 이상 1 미만의 난수를 주는 함수 — 테스트는 고정된 값을 넣는다. */
export type RandomSource = () => number

function shuffle<T>(items: readonly T[], random: RandomSource): T[] {
  const result = [...items]
  for (let index = result.length - 1; index > 0; index -= 1) {
    const swap = Math.floor(random() * (index + 1))
    ;[result[index], result[swap]] = [result[swap], result[index]]
  }
  return result
}

export interface DrawnQuestion {
  question: WrittenQuestion
  /** 화면에 보이는 순서의 선택지. */
  options: string[]
  /** `options` 안의 정답 자리. */
  answerIndex: number
}

/** 이번 판의 필기 다섯 문항 — 문제와 선택지 순서를 섞는다. */
export function drawWritten(random: RandomSource): DrawnQuestion[] {
  return shuffle(WRITTEN_BANK, random)
    .slice(0, WRITTEN_COUNT)
    .map((question) => {
      const options = shuffle(question.options, random)
      return {
        question,
        options,
        answerIndex: options.indexOf(question.options[0]),
      }
    })
}
