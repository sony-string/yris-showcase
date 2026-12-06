import type { DemoCharacter, LandingDemo } from '../landing-demo'
import { guideBlock, SOURCE_CHUNK } from './evidence'

/**
 * 가이드 데모 — 체인소 맨(운영 animeId 4). 디시 체인소맨 갤러리(`chainsaw`)에서 온 사람에게 보인다.
 *
 * 출처(2026-10-25 조회):
 * - 회차 번호·제목: 운영 `GET /v1/anime/4/episodes?lang=ko|en`. en 제목은 응답이 대문자라 첫 글자만 크게 고쳤다.
 * - 스틸: TMDB TV 114410 시즌 1 회차 `still_path`(1~3화 원본을 열어 피·노출 없는 것 확인).
 * - 인물·첫 등장 회차·관계선: `GET /v1/anime/4/guide?season=1&episode=1..7&lang=ko|en`의 `character-graph`.
 *   관계선은 `relations[].tag`의 호감·중립·적대이고 「복합」은 중립으로 그렸다. 7화까지 11명 중 9명만 골랐다
 *   (좁은 화면 관계도에 들어가게) — 6화 히로카즈·코베니를 뺐다.
 * - 관계도 이름: 좁은 화면에서 겹치지 않게 작품 안에서 흔히 부르는 짧은 이름으로 줄였다(가이드는 성까지 쓴다).
 * - 회차 요약 줄: 같은 응답의 `episode-summary.summaryBase[].title` 중 죽음·배신이 드러나지 않는 줄.
 * - 챗봇 문답: 운영 가이드 챗봇이 1화 기준으로 질문마다 새 대화에서 낸 답(2026-10-25). 근거는 바탕 답의 것.
 */

const ASSET = 'https://asset.yris.live/character/4/4:character:'

function character(
  id: string,
  name: DemoCharacter['name'],
  file: string,
  firstEpisode: number,
  x: number,
  y: number,
): DemoCharacter {
  return { id, name, firstEpisode, x, y, imageUrl: `${ASSET}${file}.img` }
}

export const CHAINSAW_MAN_DEMO: LandingDemo = {
  slug: 'chainsaw-man',
  animeId: 4,
  title: { ko: '체인소 맨', en: 'Chainsaw Man' },
  shortTitle: { ko: '체인소 맨', en: 'Chainsaw Man' },
  seasonEpisodeCount: 12,
  episodes: [
    {
      episode: 1,
      title: { ko: '개와 체인소', en: 'Dog & Chainsaw' },
      stillPath: '/dDwTq0HNQGMCpEdVQQyksvJvUcP.jpg',
    },
    {
      episode: 2,
      title: { ko: '도쿄 도착', en: 'Arrival in Tokyo' },
      stillPath: '/sHT11G9NrSxYCTPLJn0Uo8UGVys.jpg',
    },
    {
      episode: 3,
      title: { ko: '냐코의 행방', en: "Meowy's Whereabouts" },
      stillPath: '/rBsJMk7RMG0KkcwNMw85wL6NRMv.jpg',
    },
    {
      episode: 4,
      title: { ko: '구출', en: 'Rescue' },
      stillPath: '/xKHaV7lbRU6AHijcAsGmJgXWcBi.jpg',
    },
    {
      episode: 5,
      title: { ko: '총의 악마', en: 'Gun Devil' },
      stillPath: '/5OX1F7rJY5GUrxJ3ll8PWABzTN3.jpg',
    },
    {
      episode: 6,
      title: { ko: '덴지를 죽여라', en: 'Kill Denji' },
      stillPath: '/uHxdaAAeQUDszXPkzmYDDz04fmd.jpg',
    },
    {
      episode: 7,
      title: { ko: '키스의 맛', en: 'The Taste of a Kiss' },
      stillPath: '/iUCOrXRCuc17081EZb0i2OnNDtA.jpg',
    },
  ],
  summaries: [
    { ko: '공안의 제안', en: 'An Offer from Public Safety' },
    { ko: '새로운 파트너 파워', en: 'New Partner Power' },
    { ko: '덴지 vs 박쥐의 악마', en: 'Denji vs Bat Devil' },
    { ko: '덴지 vs 거머리의 악마', en: 'Denji vs Leech Devil' },
    { ko: '모리노 호텔 잠입', en: 'Infiltration of Hotel Morin' },
    { ko: '8층에 갇히다', en: 'Trapped on the Eighth Floor' },
    { ko: '특이 4과 환영회', en: 'Division 4 Welcome Gathering' },
  ],
  // 좌표는 프리렌 데모와 같은 자리를 첫 등장 순서대로 쓴다(겹치지 않는다고 확인된 배치).
  characters: [
    character(
      'denji',
      { ko: '덴지', en: 'Denji' },
      'denji.699f94173503d68e',
      1,
      200,
      150,
    ),
    character(
      'makima',
      { ko: '마키마', en: 'Makima' },
      'makima.24f6d88fdb8dbef3',
      1,
      58,
      41,
    ),
    character(
      'pochita',
      { ko: '포치타', en: 'Pochita' },
      'pochita.62ad7e04f32f6649',
      1,
      29,
      195,
    ),
    character(
      'zombie',
      { ko: '좀비의 악마', en: 'Zombie Devil' },
      'zombie-no-akuma.71099ac1de695ec2',
      1,
      284,
      250,
    ),
    character(
      'aki',
      { ko: '아키', en: 'Aki' },
      'aki-hayakawa.ad6ad84cc5a33163',
      2,
      371,
      24,
    ),
    character(
      'power',
      { ko: '파워', en: 'Power' },
      'power.1a59ef3fb799d98e',
      2,
      146,
      5,
    ),
    character(
      'bat',
      { ko: '박쥐의 악마', en: 'Bat Devil' },
      'koumori-no-akuma.7dd387dd18ca4513',
      3,
      108,
      260,
    ),
    character(
      'himeno',
      { ko: '히메노', en: 'Himeno' },
      'himeno.d20de908d306c53b',
      4,
      369,
      240,
    ),
    character(
      'eternity',
      { ko: '영원의 악마', en: 'Eternity Devil' },
      'eien-no-akuma.1d418f2e9f369643',
      6,
      284,
      20,
    ),
  ],
  relations: [
    { from: 'denji', to: 'pochita', lines: [[1, 'affinity']] },
    { from: 'denji', to: 'zombie', lines: [[1, 'hostility']] },
    {
      from: 'denji',
      to: 'makima',
      lines: [
        [1, 'neutral'],
        [4, 'affinity'],
      ],
    },
    {
      from: 'aki',
      to: 'denji',
      lines: [
        [2, 'hostility'],
        [4, 'neutral'],
      ],
    },
    {
      from: 'aki',
      to: 'makima',
      lines: [
        [2, 'neutral'],
        [4, 'affinity'],
        [5, 'neutral'],
        [6, 'affinity'],
      ],
    },
    {
      from: 'denji',
      to: 'power',
      lines: [
        [2, 'neutral'],
        [4, 'affinity'],
      ],
    },
    { from: 'makima', to: 'power', lines: [[2, 'neutral']] },
    { from: 'bat', to: 'power', lines: [[3, 'hostility']] },
    { from: 'denji', to: 'bat', lines: [[3, 'hostility']] },
    { from: 'aki', to: 'power', lines: [[4, 'neutral']] },
    {
      from: 'aki',
      to: 'himeno',
      lines: [
        [4, 'neutral'],
        [5, 'affinity'],
      ],
    },
    { from: 'denji', to: 'himeno', lines: [[5, 'neutral']] },
    { from: 'denji', to: 'eternity', lines: [[6, 'hostility']] },
  ],
  questions: [
    {
      key: 'who',
      question: { ko: '포치타는 누구야?', en: 'Who is Pochita?' },
      answer: {
        ko: '시즌 1 · 1화 줄거리에서 포치타는 덴지와 함께 악마를 사냥하는 체인소의 악마입니다. 포치타가 다쳤을 때 덴지가 피를 나눠 줘 둘은 친구가 되었고, 포치타는 덴지에게 심장을 주는 대신 그의 꿈을 보여 달라는 계약을 맺습니다.',
        en: 'According to the Season 1, Episode 1 character record, Pochita is the chainsaw devil who became Denji’s companion. He gives Denji his heart in exchange for seeing Denji’s dreams.',
      },
      evidence: {
        ko: [guideBlock('character-graph'), SOURCE_CHUNK],
        en: [guideBlock('character-graph')],
      },
    },
    {
      key: 'spoiler',
      question: {
        ko: '덴지는 앞으로 어떻게 돼?',
        en: 'What happens to Denji later?',
      },
      answer: {
        ko: '시즌 1 · 1화 줄거리에서는 마키마가 덴지에게 공안 데블 헌터로 들어오라고 제안합니다. 그 뒤 덴지에게 어떤 일이 생기는지는 1화까지의 이야기에는 나오지 않습니다.',
        en: 'What happens to Denji beyond Season 1, Episode 1 does not come up in the story you’ve watched. In Season 1, Episode 1’s dialogue, Pochita gives Denji his heart, and Makima offers him a choice between dying as a devil and being raised by her as a human.',
      },
      evidence: {
        ko: [guideBlock('timeline')],
        en: [SOURCE_CHUNK, SOURCE_CHUNK],
      },
    },
  ],
}
