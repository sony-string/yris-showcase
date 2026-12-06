import type { TFunction } from 'i18next'
import {
  DISASTER_LEVELS,
  MAX_POINTS,
  SAITAMA_TOTAL,
  disasterLevelOf,
  gradeOf,
  memberNumberOf,
  rankOf,
} from '../hero-rank-data'
import type { ExamScores, Grade, Strengths } from '../hero-rank-data'
import { ONE_PUNCH_MAN_RIGHTS } from '../HeroRankFrame'
import { portraitOf, portraitSrc } from '../license-portrait'

/**
 * 회원증 이미지(세로 1080×1350)에 싣는 내용 — 문구는 지금 언어로 다 푼 값이다. 그리는 쪽은
 * `draw-license-card.ts`(canvas)이고, 화면 캡처가 아니라 저장용 카드다.
 */
export interface LicenseCard {
  grade: Grade
  /** 사진 칸 — 같은 사이트 그림 주소와 그 아래 두 줄(이름·등급 꼬리표). */
  portrait: { src: string; name: string; tag: string }
  heading: string
  title: string
  nameLabel: string
  /** 적은 이름 — 비었으면 `noName`을 흐리게 그린다. */
  name: string
  noName: string
  gradeLabel: string
  numberLabel: string
  number: string
  issuedLabel: string
  issued: string
  bestLabel: string
  best: string
  worstLabel: string
  worst: string
  duty: string
  /** 도장 — 합격이면 등급 글자, 불합격이면 「불합격」. */
  stamp: string
  statsTitle: string
  stats: { label: string; ratio: number }[]
  disasterTitle: string
  disasters: { label: string; isReached: boolean }[]
  disasterNote: string
  saitama: string
  cta: string
  url: string
  /** 카드 아래 출처 줄 — 사진 칸의 공식 그림 출처와 권리 표기. */
  credit: string
}

export interface LicenseInput {
  total: number
  scores: ExamScores
  strengths: Strengths | null
  name: string
}

const STAT_ORDER = ['punch', 'reaction', 'jump', 'side', 'written'] as const

/** 카드에 적는 주소 — 공유 주소 정본(yris.moe)의 이벤트 시작 주소다. 결과 쿼리는 싣지 않는다. */
const CARD_URL = 'yris.moe/event/hero-rank'

function capitalize(value: string): string {
  return value.charAt(0).toUpperCase() + value.slice(1)
}

export function licenseCardOf(
  input: LicenseInput,
  t: TFunction,
  language: string,
): LicenseCard {
  const grade = gradeOf(input.total)
  const rank = rankOf(input.total)
  const level = disasterLevelOf(grade)
  const reach = level === null ? -1 : DISASTER_LEVELS.indexOf(level)
  const best =
    input.strengths === null ? 'Even' : capitalize(input.strengths.best)
  const worst =
    input.strengths === null ? 'Even' : capitalize(input.strengths.worst)
  const hero = portraitOf(grade)
  return {
    grade,
    portrait: {
      src: portraitSrc(hero),
      name: t(`event.heroRank.portrait.name.${hero}`),
      tag: t(`event.heroRank.portrait.rank.${hero}`),
    },
    heading: t('event.heroRank.card.heading'),
    title: t('event.heroRank.license.title'),
    nameLabel: t('event.heroRank.license.name'),
    name: input.name.trim(),
    noName: t('event.heroRank.license.noName'),
    gradeLabel:
      grade === 'fail' || rank === null
        ? t('event.heroRank.grade.fail')
        : t('event.heroRank.grade.rank', { grade, rank }),
    numberLabel: t('event.heroRank.license.number'),
    number: memberNumberOf(input.total) ?? t('event.heroRank.license.pending'),
    issuedLabel: t('event.heroRank.license.issued'),
    issued: new Date().toLocaleDateString(language),
    bestLabel: t('event.heroRank.license.best'),
    best: t(`event.heroRank.license.best${best}`),
    worstLabel: t('event.heroRank.license.worst'),
    worst: t(`event.heroRank.license.worst${worst}`),
    duty: t(`event.heroRank.license.duty${grade === 'fail' ? 'Fail' : grade}`),
    stamp: grade === 'fail' ? t('event.heroRank.grade.fail') : grade,
    statsTitle: t('event.heroRank.license.stats'),
    stats: STAT_ORDER.map((test) => ({
      label: t(`event.heroRank.license.stat.${test}`),
      ratio: input.scores[test] / MAX_POINTS[test],
    })),
    disasterTitle: t('event.heroRank.license.disaster'),
    disasters: DISASTER_LEVELS.map((entry, index) => ({
      label: t(`event.heroRank.disaster.${entry}`),
      isReached: index <= reach,
    })),
    disasterNote:
      level === null
        ? t('event.heroRank.license.disasterNone')
        : t('event.heroRank.license.disasterReach', {
            level: t(`event.heroRank.disaster.${level}`),
          }),
    saitama: t('event.heroRank.card.saitama', {
      saitama: SAITAMA_TOTAL,
      total: input.total,
    }),
    cta: t('event.heroRank.card.cta'),
    url: CARD_URL,
    credit: `${t('event.heroRank.card.credit')} · ${ONE_PUNCH_MAN_RIGHTS}`,
  }
}

/** 저장 파일 이름 — `yris-hero-rank-B.png`. */
export function licenseImageFileName(grade: Grade): string {
  return `yris-hero-rank-${grade}.png`
}
