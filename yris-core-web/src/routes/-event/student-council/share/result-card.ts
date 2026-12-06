import type { TFunction } from 'i18next'
import type { Heroine, HeroineId } from '../quiz-data'

/**
 * 결과 카드 이미지(세로 1080×1350)에 싣는 내용 — 문구는 지금 언어로 다 푼 값이다. 그리는 쪽은
 * `draw-result-card.ts`(canvas)이고, 화면 캡처가 아니라 저장용 카드다.
 */
export interface ResultCard {
  heroineId: HeroineId
  /** 장면 컷 — 같은 사이트 그림(`/images/event/student-council/…`)만 쓴다(관계도 그림은 교차 출처라 못 그린다). */
  stillSrc: string
  /** 위 노랑 알약 — 작품 이름. */
  work: string
  /** 「당신의 취향 히로인은」. */
  heading: string
  /** 「코토부키 히사코!」. */
  name: string
  role: string
  /** 반전 문구 — 오토리 탄만. */
  twist?: { note: string; line: string }
  /** 「당신은 ~한 타입에 약한 사람」. */
  weakFor: string
  /** 분홍 한 줄 — 「판정 완료. …」. */
  kicker: string
  /** 아래 분홍 알약 — 「나도 해 보기 →」. */
  cta: string
  /** 그 아래 주소 — `yris.moe/event/student-council`. */
  url: string
  /** 맨 아래 작은 출처 줄. */
  credit: string
}

/** 카드를 PNG로 만든다 — 기본은 `drawResultCard`, 테스트는 가짜를 넘긴다(jsdom은 그림을 그리지 못한다). */
export type CreateResultImage = (card: ResultCard) => Promise<Blob>

/** 카드에 적는 주소 — 공유 주소 정본(yris.moe)의 이벤트 시작 주소다. 결과 쿼리는 싣지 않는다(받은 사람이 직접 해 보게). */
const CARD_URL = 'yris.moe/event/student-council'

export function resultCardOf(heroine: Heroine, t: TFunction): ResultCard {
  const name = t(heroine.nameKey)
  return {
    heroineId: heroine.id,
    stillSrc: heroine.stillSrc,
    work: t('event.studentCouncil.work'),
    heading: t('event.studentCouncil.result.heading'),
    name: t('event.studentCouncil.result.name', { name }),
    role: t(heroine.roleKey),
    ...(heroine.twist !== undefined && {
      twist: { note: t(heroine.twist.noteKey), line: t(heroine.twist.lineKey) },
    }),
    weakFor: t(heroine.weakForKey),
    kicker: t('event.studentCouncil.result.kicker'),
    cta: t('event.studentCouncil.card.cta'),
    url: CARD_URL,
    credit: t('event.studentCouncil.credit.artwork'),
  }
}

/** 저장 파일 이름 — `yris-student-council-hisako.png`. */
export function resultImageFileName(id: HeroineId): string {
  return `yris-student-council-${id}.png`
}
