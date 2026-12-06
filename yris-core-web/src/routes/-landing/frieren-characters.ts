import type { LocalizedText } from './frieren-episodes'

/**
 * 장송의 프리렌 인물 — 서비스 가이드 인물 관계도가 쓰는 공식 이미지(사용자 결정 2026-10-15).
 *
 * 출처: 운영 `GET https://api.yris.live/v1/anime/6/guide?season=1&episode=1|3&lang=ko|en`의
 * `character-graph` 블록 `view.characters[].name`·`image`, 2026-10-15 조회. 첫 등장 회차는 그 인물이
 * 관계도에 처음 실린 회차다(1화 응답에 넷, 3화 응답에 크발이 더해진다).
 *
 * 저절로 노출하는 범위가 3화까지라(`AUTO_REVEAL_EPISODE`) 3화까지 나온 다섯 명만 둔다. 인물 이미지와
 * 이름은 회차 잠금 대상이다(constraints C-1) — 4화 이후 인물은 여기 더하지 말고, 경계 데모의 경계가 그
 * 회차에 닿았을 때만(스크롤 7화·직접 옮김) 쓰는 쪽이 따로 들고 간다. 이미지가 안 오면 쓰는 쪽이 이름 첫 글자
 * 칩으로 폴백한다.
 *
 * `id`는 `guide-demo-data.ts`의 `DemoCharacterId`와 같은 낱말이라 관계도 데이터와 바로 잇는다.
 */

export type FrierenCharacterId =
  'frieren' | 'himmel' | 'heiter' | 'fern' | 'qual'

export interface FrierenCharacter {
  id: FrierenCharacterId
  name: LocalizedText
  /** 인물 관계도에 처음 실린 회차. */
  firstEpisode: number
  /** 공식 인물 이미지(PNG, `asset.yris.live`). */
  imageUrl: string
}

const ASSET = 'https://asset.yris.live/character/6/6:character:'

export const FRIEREN_CHARACTERS: readonly FrierenCharacter[] = [
  {
    id: 'frieren',
    name: { ko: '프리렌', en: 'Frieren' },
    firstEpisode: 1,
    imageUrl: `${ASSET}frieren.c71e01c64c4ee4c3.img`,
  },
  {
    id: 'himmel',
    name: { ko: '힘멜', en: 'Himmel' },
    firstEpisode: 1,
    imageUrl: `${ASSET}himmel.195059c10c590166.img`,
  },
  {
    id: 'heiter',
    name: { ko: '하이터', en: 'Heiter' },
    firstEpisode: 1,
    imageUrl: `${ASSET}heiter.bafc54f7b47a3575.img`,
  },
  {
    id: 'fern',
    name: { ko: '페른', en: 'Fern' },
    firstEpisode: 1,
    imageUrl: `${ASSET}fern.61e4d26b19b03a74.img`,
  },
  {
    id: 'qual',
    name: { ko: '크발', en: 'Qual' },
    firstEpisode: 3,
    imageUrl: `${ASSET}qual.2379d86677db3210.img`,
  },
]

/** 인물 공식 이미지 주소. 이 목록에 없는 인물(4화 이후)이면 `null`. */
export function frierenCharacterImage(id: string): string | null {
  return FRIEREN_CHARACTERS.find((item) => item.id === id)?.imageUrl ?? null
}
