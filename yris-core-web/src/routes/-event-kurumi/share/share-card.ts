/**
 * 결과 공유 이미지(세로 1080×1350)에 싣는 내용 — 두 게임이 같은 틀에 자기 결과를 채운다. 그리는 쪽은
 * `draw-share-card.ts`(canvas)이고, 화면 캡처가 아니라 공유 전용 카드다.
 */
export interface ShareCard {
  /** 머리 띠 오른쪽 알약 — 이벤트 이름(「쿠루미 투자 대작전」). */
  brand: string
  /** 카드 맨 위 꼬리표 — 「GAME 1 · 청산이냐 개부자냐」. */
  eyebrow: string
  /** 제목 위 작은 글 — 「내 결과」. */
  caption: string
  /** 인물 표정 그림 — 같은 사이트 파일(`/images/event/kurumi/…`)만 쓴다(교차 출처 그림은 canvas를 오염시킨다). */
  image: string
  /** 그림을 흑백으로 — 게임 1에서 쿠루미 아닌 인물이 청산된 판. 없으면 그대로 그린다. */
  grayscale?: boolean
  headline: string
  /** 큰 제목 글자색 — 테두리는 늘 먹색이다. */
  headlineColor: 'primary' | 'secondary' | 'highlight'
  /** 제목 아래 알약 — 게임 1은 레버리지, 게임 2는 별명. */
  tag: string
  /** 크림 상자 — 게임 1은 칭호, 게임 2는 한 줄 독설. */
  box: { label: string; text: string; detail?: string }
  /** 기록 칸 — 게임 1만(최고 잔고·버틴 시간). */
  stats: readonly { label: string; value: string }[]
  /** 아래 큰 알약 — 「나도 해 보기 →」. */
  cta: string
  /** 그 아래 주소 — `yris.moe/event/kurumi/trade`. */
  url: string
  /** 맨 아래 작은 출처 줄. */
  credit: string
}

/** 카드를 PNG로 만든다 — 기본은 `drawShareCard`, 테스트는 가짜를 넘긴다(jsdom은 그림을 그리지 못한다). */
export type CreateShareImage = (card: ShareCard) => Promise<Blob>

/** 카드에 적는 주소의 머리 — 공유 주소 정본(yris.moe)이다. */
export const SHARE_CARD_HOST = 'yris.moe'
