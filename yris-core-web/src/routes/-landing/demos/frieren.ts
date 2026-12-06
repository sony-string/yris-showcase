import type { DemoCharacter, LandingDemo } from '../landing-demo'
import {
  FRIEREN_ANIME_ID,
  FRIEREN_EPISODES,
  FRIEREN_SEASON1_EPISODE_COUNT,
} from '../frieren-episodes'
import { frierenCharacterImage } from '../frieren-characters'
import { guideBlock, SOURCE_CHUNK } from './evidence'

/**
 * 가이드 데모 — 장송의 프리렌(운영 animeId 6). 출발 갤러리가 맞는 작품이 없을 때의 기본 데모다.
 *
 * 출처: 운영 가이드 데이터 2026-10-15 조회.
 * - 회차 번호·제목·스틸: `frieren-episodes.ts`(같이보기 그림과 같은 원본)
 * - 인물·첫 등장 회차·관계선: `GET /v1/anime/6/guide?season=1&episode=1..7&lang=ko|en`의 `character-graph`
 *   (`view.characters[].relations[].tag`의 호감·중립·적대 — 같은 쌍이 회차마다 바뀌면 바뀐 회차부터 따른다)
 * - 회차 요약 줄: 같은 응답의 `episode-summary.summaryBase[].title`
 * - 챗봇 문답: 가이드 챗봇이 프리렌 1화 기준으로 질문마다 새 대화에서 실제로 낸 답(2026-10-20). 근거는 바탕
 *   답의 것 그대로다.
 */

const ASSET = 'https://asset.yris.live/character/6/6:character:'

/**
 * 4화 이후 인물의 공식 이미지 — 경계가 그 회차에 닿았을 때만 그린다. `frieren-characters.ts`는 표지 등
 * 저절로 보이는 3화까지 인물만 들고 있어 여기 따로 둔다.
 * 출처: 운영 `GET /v1/anime/6/guide?season=1&episode=4|5|7`의 `view.characters[].image`, 2026-10-15.
 */
const LATER_CHARACTER_IMAGES: Readonly<Record<string, string>> = {
  eisen: `${ASSET}eisen.61d7f0d416d2776c.img`,
  flamme: `${ASSET}flamme.6888460ccd167139.img`,
  stark: `${ASSET}stark.349ac186da48c440.img`,
  aura: `${ASSET}aura.47d66ee137bb3102.img`,
}

function character(
  id: string,
  name: DemoCharacter['name'],
  firstEpisode: number,
  x: number,
  y: number,
): DemoCharacter {
  return {
    id,
    name,
    firstEpisode,
    x,
    y,
    imageUrl: frierenCharacterImage(id) ?? LATER_CHARACTER_IMAGES[id] ?? null,
  }
}

export const FRIEREN_DEMO: LandingDemo = {
  slug: 'frieren',
  animeId: FRIEREN_ANIME_ID,
  title: { ko: '장송의 프리렌', en: 'Frieren: Beyond Journey’s End' },
  shortTitle: { ko: '프리렌', en: 'Frieren' },
  seasonEpisodeCount: FRIEREN_SEASON1_EPISODE_COUNT,
  episodes: FRIEREN_EPISODES,
  summaries: [
    { ko: '용사들의 귀환과 해산', en: 'Return of the Heroes and Disbandment' },
    {
      ko: '창월초 꽃을 찾아서',
      en: 'The Search for Blue-Moon Weed Flowers',
    },
    { ko: '부패의 현로 크발 토벌', en: 'Defeating the Sage of Corruption' },
    { ko: '플람메의 진짜 마도서', en: 'The Authentic Grimoire of Flamme' },
    { ko: '겁쟁이 제자 슈타르크', en: 'Stark the Cowardly Apprentice' },
    {
      ko: '슈타르크의 결의와 용의 토벌',
      en: "Stark's Resolve and the Dragon's Defeat",
    },
    {
      ko: '여정의 기억과 해방 축제',
      en: "A Journey's Memories and the Liberation Festival",
    },
  ],
  // 좌표는 프리렌을 가운데 두고 둘레에 놓았다 — 7화(9명, 「첫 등장」 넷 이상)에서도 서로 덮이지 않는다.
  characters: [
    character('frieren', { ko: '프리렌', en: 'Frieren' }, 1, 200, 150),
    character('himmel', { ko: '힘멜', en: 'Himmel' }, 1, 58, 41),
    character('heiter', { ko: '하이터', en: 'Heiter' }, 1, 29, 195),
    character('fern', { ko: '페른', en: 'Fern' }, 1, 284, 250),
    character('qual', { ko: '크발', en: 'Qual' }, 3, 371, 24),
    character('eisen', { ko: '아이젠', en: 'Eisen' }, 4, 146, 5),
    character('flamme', { ko: '플람메', en: 'Flamme' }, 4, 108, 260),
    character('stark', { ko: '슈타르크', en: 'Stark' }, 5, 369, 240),
    character('aura', { ko: '아우라', en: 'Aura' }, 7, 284, 20),
  ],
  relations: [
    { from: 'frieren', to: 'himmel', lines: [[1, 'affinity']] },
    { from: 'frieren', to: 'heiter', lines: [[1, 'affinity']] },
    { from: 'heiter', to: 'fern', lines: [[1, 'affinity']] },
    {
      from: 'frieren',
      to: 'fern',
      lines: [
        [1, 'neutral'],
        [2, 'affinity'],
      ],
    },
    { from: 'qual', to: 'frieren', lines: [[3, 'hostility']] },
    { from: 'eisen', to: 'frieren', lines: [[4, 'affinity']] },
    { from: 'flamme', to: 'frieren', lines: [[4, 'affinity']] },
    {
      from: 'stark',
      to: 'eisen',
      lines: [
        [5, 'neutral'],
        [6, 'affinity'],
      ],
    },
    { from: 'stark', to: 'fern', lines: [[6, 'affinity']] },
    { from: 'stark', to: 'frieren', lines: [[6, 'affinity']] },
    { from: 'aura', to: 'frieren', lines: [[7, 'hostility']] },
  ],
  questions: [
    {
      key: 'who',
      question: { ko: '페른은 누구야?', en: 'Who is Fern?' },
      answer: {
        ko: '시즌 1 · 1화 줄거리에 따르면 페른은 남부 지방의 전쟁 고아로, 하이터가 거두어 키운 아이입니다. 마법 재능이 뛰어나고 어린 나이에도 마력 조작 능력이 높으며, 하이터의 부탁으로 프리렌에게 마법을 배웁니다.',
        en: 'According to the Season 1, Episode 1 plot record, Fern is a young war orphan from the Southern Lands whom Heiter took in. She has strong mana control and is learning magic under Frieren’s instruction.',
      },
      evidence: {
        ko: [guideBlock('character-graph')],
        en: [guideBlock('character-graph')],
      },
    },
    {
      key: 'spoiler',
      question: {
        ko: '앞으로 누가 동료가 돼?',
        en: 'Who joins the party later?',
      },
      answer: {
        ko: '시즌 1 · 1화까지의 이야기에는 새로 동료가 되는 인물이 나오지 않습니다. 시즌 1 · 1화 대사에 따르면 아이젠은 프리렌의 동행 요청을 거절했고, 하이터가 페른을 여행에 데려가 달라고 부탁했을 때 프리렌도 거절했습니다.',
        en: 'Who joins the party later does not come up in the story up to Season 1, Episode 1.',
      },
      evidence: {
        ko: [SOURCE_CHUNK, SOURCE_CHUNK],
        en: [],
      },
    },
  ],
}
