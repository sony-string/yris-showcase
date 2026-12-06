import type { RelationLine } from './force-graph'

/**
 * 자체 렌더러의 공통 모델.
 *
 * 렌더 함수는 JSX가 아니라 이 자료 구조를 돌려준다 — 카드 배치·오버레이(교정 지목·마스킹
 * 하이라이트)를 한 곳에서 그리기 위해서다. 조형은 사용자 화면과 같은 문법(코랄 머리선 ·
 * 스몰캡 블록 라벨 · 큰 한글 제목 · 회색 카드)을 따르고, 값의 해석은 계약 봉투만 본다.
 */

/** 전투 기록의 한 진영이 세운 인원 — 「지휘 · 리안」처럼 역할과 이름이 한 줄로 선다. */
export interface PreviewForce {
  role: string
  members: string
}

/** 나란히 서는 진영 카드 — 전투 기록의 교전 세력. */
export interface PreviewSide {
  name: string
  forces: PreviewForce[]
}

export interface PreviewField {
  label: string
  value?: string
  /** 아직 값이 없어 회색으로 눕는 자리 — 끝나지 않은 전투의 결과. */
  isPending?: boolean
  /** 알약으로 눕는 짧은 값들 — 전투가 남긴 영향. */
  chips?: string[]
  /** 테두리 상자로 나란히 서는 진영들. */
  sides?: PreviewSide[]
}

/** 바깥으로 나가는 링크 — 주소가 비면 비활성 톤으로 선다. */
export interface PreviewLink {
  label: string
  href: string
}

export interface PreviewCard {
  /**
   * 본문 안 그 카드의 자리. 상세가 준 카드 지목 행과 이 값으로 짝짓는다.
   *
   * 계약 규약대로 게시본 봉투가 아니라 **캐논 본문(봉투의 `view`) 기준**이다 — `battle.0`,
   * `columns.evidence.2`처럼 봉투 접두어 없이 시작하고, 빈 문자열이 본문 최상위다.
   */
  viewPath: string
  title?: string
  body?: string
  fields?: PreviewField[]
  /** 카드 오른쪽에 붙는 짧은 꼬리표 — 단서·타임라인의 회차, 인물의 다른 이름. */
  chip?: string
  /** 카드 머리에 붙는 작은 코랄 라벨 — 시즌 구간 같은 자리다. */
  eyebrow?: string
  tags?: string[]
  /** 인물 색처럼 계약이 실어 준 색. 없으면 화면 기본색으로 선다. */
  accent?: string
  /** 카드 오른쪽에 붙는 링크 단추 — 삽입곡의 YouTube·Spotify. */
  links?: PreviewLink[]
  /** 진행 중·종료 같은 상태 꼬리표. */
  state?: { label: string; isOpen: boolean }
  /** 지금 경계에 해당하는 카드 — 타임라인·시즌이 「지금 여기」로 표시한다. */
  isCurrent?: boolean
  /** 표 레이아웃의 한 줄. */
  cells?: string[]
  /** 이 카드만 렌더에 실패했을 때의 원본 조각 — 나머지 카드는 그대로 산다. */
  raw?: unknown
}

/** 증거/추론 보드처럼 열이 고정된 블록의 한 열. */
export interface PreviewColumn {
  key: string
  label: string
  cards: PreviewCard[]
}

/**
 * 인물 관계도의 방향 관계 하나. 그래프의 선 하나가 곧 이 값이고, 선을 누르면 상세도 여기서
 * 나온다 — 캔버스·상세·범례가 같은 값을 본다.
 */
export interface PreviewGraphEdge {
  id: string
  from: string
  to: string
  description: string
  tags: string[]
  color: string
  line: RelationLine
  /** 감정 선의 이름 — 호감·적대·중립·복합. */
  emotion: string
  /** 관계 유형의 이름 — 동료·경쟁처럼 계약이 색을 붙여 준 축. */
  relationType: string
}

/** 그래프가 그리는 인물 하나. 배치 좌표(0~1 비율)는 계약이 실어 준 경우에만 있다. */
export interface PreviewGraphNode {
  name: string
  alias: string
  color: string
  imageUrl?: string
  x?: number
  y?: number
  /** 노드를 눌렀을 때 여는 설명. */
  description: string
  tags: string[]
  details: PreviewField[]
}

/**
 * 인물 관계도가 그리는 것 전부 — 카드(`cards`)는 값 교정 지목 표면이고, 그래프는 이 값만 본다.
 */
export interface PreviewGraph {
  nodes: PreviewGraphNode[]
  edges: PreviewGraphEdge[]
  /** 참이면 인물 노드를 이미지로 세운다. 거짓이면 이름 첫 글자를 세운다. */
  isImageMode: boolean
}

export interface PreviewLegendEntry {
  label: string
  color?: string
  line?: RelationLine
}

/** 범례 한 묶음 — 「관계 유형」과 「감정 선」이 각각 한 묶음이다. */
export interface PreviewLegendGroup {
  label: string
  entries: PreviewLegendEntry[]
}

/**
 * 카드 배치 종류. 블록마다 배치가 다르므로 렌더 함수가 골라 준다.
 * - `beats` 번호 붙은 세로 카드 · `people` 관계 캔버스 + 인물 카드
 * - `grid-outline`·`grid-filled` 2열 카드(테두리·회색) · `timeline` 레일
 * - `music` 곡 줄 · `battle` 기록 카드 · `columns` 고정 열 보드 · `table` 표
 */
export type PreviewLayout =
  | 'beats'
  | 'people'
  | 'grid-outline'
  | 'grid-filled'
  | 'timeline'
  | 'music'
  | 'battle'
  | 'columns'
  | 'table'

/**
 * 리드 문장. 본문 최상위에 붙는 값이라 지목 자리도 본문 최상위다.
 *
 * **회차별 요약의 줄거리 한 문단만** 이 자리를 쓴다 — 나머지 블록의 안내 문장은 사용자 화면과
 * 같이 머리 아래 작은 회색 캡션으로 눕는다.
 */
export interface PreviewLead {
  text: string
  /**
   * 계약 값에서 온 리드는 본문 최상위 자리(빈 문자열)를 든다 — 계약이 그 행을 내면 그때 지목
   * 대상이 된다. 자리가 없으면 짝을 찾지 않는다.
   */
  viewPath?: string
  /** 이 문장을 낸 본문 최상위 키 — 값 교정 폼이 이 칸을 맨 앞에 세운다. */
  field?: string
}

/**
 * 머리 아래 작은 회색 캡션. 계약 값에서 온 캡션은 그 자리(`viewPath`)를 함께 들고 와
 * 지목 대상이 된다 — 화면 문구로 굳힌 캡션에는 자리가 없다.
 */
export interface PreviewCaption {
  text: string
  viewPath?: string
  /** 이 문장을 낸 본문 최상위 키 — 값 교정 폼이 이 칸을 맨 앞에 세운다. */
  field?: string
}

export interface PreviewModel {
  /** 블록 종류의 원문 슬러그 — 어느 계약으로 그린 화면인지 검수자가 바로 본다. */
  slug: string
  /** 참이면 카드로 세우지 못한 블록이다 — 슬러그 라벨 + 원본 JSON으로 선다. */
  isFallback: boolean
  /** 블록 머리의 스몰캡 영문 라벨. */
  overline: string
  /** 블록 머리의 큰 한글 제목. */
  title: string
  /** 머리 오른쪽 회차 칩. */
  badge?: string
  caption?: PreviewCaption
  lead?: PreviewLead
  layout: PreviewLayout
  cards: PreviewCard[]
  columns?: PreviewColumn[]
  graph?: PreviewGraph
  legend?: PreviewLegendGroup[]
  tableHeaders?: string[]
}

export type BlockRenderer = (
  view: unknown,
  lang: string,
) => Omit<PreviewModel, 'slug' | 'isFallback'>

/** 봉투에서 캐논 레인 본문을 꺼낸다 — 계약이 최상위 키를 `view`·`filler_overlay` 둘로 고정했다. */
export function viewBodyOf(payload: unknown): unknown {
  return asRecord(payload).view
}

export function asRecord(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    throw new TypeError('객체가 아닙니다')
  }
  return value as Record<string, unknown>
}

export function asArray(value: unknown): unknown[] {
  if (!Array.isArray(value)) {
    throw new TypeError('배열이 아닙니다')
  }
  return value
}

/** 표시용 문자열. 객체·배열은 조각 JSON으로 떨어뜨려 화면이 `[object Object]`를 그리지 않게 한다. */
export function text(value: unknown): string {
  if (value === null || value === undefined) return ''
  if (typeof value === 'string') return value
  if (typeof value === 'number' || typeof value === 'boolean') {
    return String(value)
  }
  return JSON.stringify(value)
}

/** 문자열 목록으로 읽는다 — 계약이 한 값만 실어 보내도 목록 자리가 비지 않는다. */
export function textList(value: unknown): string[] {
  if (value === null || value === undefined || value === '') return []
  return (Array.isArray(value) ? value : [value])
    .map((entry) => text(entry))
    .filter((entry) => entry.length > 0)
}

/**
 * 배열 항목을 카드로 바꾼다. **항목 하나의 렌더 예외는 그 카드만 원본 JSON 조각으로 격리**해
 * 화면 전체가 죽지 않게 한다.
 */
export function mapCards(
  items: unknown[],
  basePath: string,
  build: (item: unknown, index: number) => Omit<PreviewCard, 'viewPath'>,
): PreviewCard[] {
  return items.map((item, index) => {
    const viewPath = `${basePath}.${index}`
    try {
      return { viewPath, ...build(item, index) }
    } catch {
      return { viewPath, title: `${basePath}[${index}]`, raw: item }
    }
  })
}
