import type { DemoCharacter, LandingDemo } from '../landing-demo'
import { guideBlock } from './evidence'

/**
 * 가이드 데모 — 사이버펑크: 엣지러너(운영 animeId 9). 디시 엣지러너 갤러리(`edgerunners2077`)에서 온 사람에게
 * 보인다.
 *
 * 출처(2026-10-25 조회):
 * - 회차 번호·제목: 운영 `GET /v1/anime/9/episodes?lang=ko|en`(ko 제목은 응답 그대로 원제 + 번역).
 * - 스틸: TMDB TV 105248 시즌 1 회차 `still_path`(1~3화 원본을 열어 피·노출 없는 것 확인).
 * - 인물·첫 등장 회차·관계선: `GET /v1/anime/9/guide?season=1&episode=1..7&lang=ko|en`의 `character-graph`
 *   (4화는 관계도 블록이 없다). 「복합」은 중립으로 그렸다. 7화까지 12명 중 9명만 골랐다.
 * - 관계도 이름: 좁은 화면에서 겹치지 않게 작품 안에서 흔히 부르는 짧은 이름으로 줄였다(가이드는 성까지 쓴다).
 * - 회차 요약 줄: 같은 응답의 `episode-summary.summaryBase[].title` 중 죽음이 드러나지 않는 줄 — 1·4·6·7화는
 *   죽음이 걸린 줄이 있어 특히 따로 골랐다.
 * - 챗봇 문답: 운영 가이드 챗봇이 1화 기준으로 질문마다 새 대화에서 낸 답(2026-10-25). 근거는 바탕 답의 것.
 */

const ASSET = 'https://asset.yris.live/character/9/9:character:'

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

export const EDGERUNNERS_DEMO: LandingDemo = {
  slug: 'edgerunners',
  animeId: 9,
  title: { ko: '사이버펑크: 엣지러너', en: 'Cyberpunk: Edgerunners' },
  shortTitle: { ko: '엣지러너', en: 'Edgerunners' },
  seasonEpisodeCount: 10,
  episodes: [
    {
      episode: 1,
      title: { ko: 'Let You Down [기대와 실망]', en: 'Let You Down' },
      stillPath: '/egBHU73t79tMg2qrqj3aJof1ibS.jpg',
    },
    {
      episode: 2,
      title: { ko: 'Like A Boy [소년처럼]', en: 'Like a Boy' },
      stillPath: '/i441OHe2TUiBMbhO9RZpF7Te1v9.jpg',
    },
    {
      episode: 3,
      title: { ko: 'Smooth Criminal [어둠의 무리]', en: 'Smooth Criminal' },
      stillPath: '/bfqnjIZal7sgnjnI3rQzC6GpoIL.jpg',
    },
    {
      episode: 4,
      title: { ko: 'Lucky You [행운아]', en: 'Lucky You' },
      stillPath: '/n1IW5dtwLGdn0dDR5Z5vwyOvDEQ.jpg',
    },
    {
      episode: 5,
      title: { ko: 'All Eyez On Me [시선 집중]', en: 'All Eyez on Me' },
      stillPath: '/Ar2jz0uKUrUVKC3r9KEaonTzOFr.jpg',
    },
    {
      episode: 6,
      title: { ko: 'Girl On Fire [불꽃에 휩싸이다]', en: 'Girl on Fire' },
      stillPath: '/hZW2QGWUYN0LxtFxbn6YGAxsGHY.jpg',
    },
    {
      episode: 7,
      title: { ko: 'Stronger [더욱 강한 모습으로]', en: 'Stronger' },
      stillPath: '/dBU8l0esjACL5ESSdsHbQNuAmnq.jpg',
    },
  ],
  summaries: [
    {
      ko: '불법 업데이트와 학교 소동',
      en: 'Illegal Updates and School Trouble',
    },
    { ko: '루시와의 파트너십', en: 'Partnership with Lucy' },
    {
      ko: '데이비드가 메인의 하이스트에 합류하다',
      en: "David Joins Maine's Heist",
    },
    {
      ko: '데이비드의 훈련과 크루 합류',
      en: "David's Training and Crew Integration",
    },
    {
      ko: '지미 쿠로사키 제압 및 영입',
      en: 'Neutralization and Recruitment of Jimmy Kurosaki',
    },
    { ko: '사이버다이브 속의 비밀', en: 'Secrets in the Cyberdive' },
    {
      ko: '루시의 과거와 비밀 임무',
      en: "Lucy's Backstory and Secret Mission",
    },
  ],
  // 좌표는 프리렌 데모와 같은 자리를 첫 등장 순서대로 쓴다(겹치지 않는다고 확인된 배치).
  characters: [
    character(
      'david',
      { ko: '데이비드', en: 'David' },
      'david-martinez.1786568c8d90721e',
      1,
      200,
      150,
    ),
    character(
      'gloria',
      { ko: '글로리아', en: 'Gloria' },
      'gloria-martinez.b9243b5b5f2798b4',
      1,
      58,
      41,
    ),
    character(
      'katsuo',
      { ko: '카츠오', en: 'Katsuo' },
      'katsuo-tanaka.7f71111f49e55156',
      1,
      29,
      195,
    ),
    character(
      'maine',
      { ko: '메인', en: 'Maine' },
      'maine.92c52b78655c3681',
      1,
      284,
      250,
    ),
    character(
      'lucy',
      { ko: '루시', en: 'Lucy' },
      'lucy.6605c713c4c5e6a9',
      2,
      371,
      24,
    ),
    character(
      'rebecca',
      { ko: '레베카', en: 'Rebecca' },
      'rebecca.11d8e3a2c89593c3',
      3,
      146,
      5,
    ),
    character(
      'dorio',
      { ko: '도리오', en: 'Dorio' },
      'dorio.2ad58122c3e72cac',
      3,
      108,
      260,
    ),
    character(
      'faraday',
      { ko: '패러데이', en: 'Faraday' },
      'faraday.21ed0696aea2e73c',
      3,
      369,
      240,
    ),
    character(
      'jimmy',
      { ko: '지미', en: 'Jimmy' },
      'jimmy-kurosaki.0ae35a66f3f282bf',
      5,
      284,
      20,
    ),
  ],
  relations: [
    { from: 'david', to: 'gloria', lines: [[1, 'affinity']] },
    { from: 'david', to: 'katsuo', lines: [[1, 'hostility']] },
    { from: 'gloria', to: 'maine', lines: [[1, 'neutral']] },
    {
      from: 'david',
      to: 'lucy',
      lines: [
        [2, 'affinity'],
        [3, 'neutral'],
        [5, 'affinity'],
      ],
    },
    {
      from: 'david',
      to: 'maine',
      lines: [
        [2, 'hostility'],
        [3, 'affinity'],
      ],
    },
    { from: 'dorio', to: 'maine', lines: [[3, 'affinity']] },
    { from: 'faraday', to: 'maine', lines: [[3, 'neutral']] },
    { from: 'david', to: 'rebecca', lines: [[3, 'affinity']] },
    { from: 'david', to: 'jimmy', lines: [[5, 'neutral']] },
    { from: 'jimmy', to: 'lucy', lines: [[5, 'affinity']] },
    { from: 'david', to: 'faraday', lines: [[7, 'neutral']] },
  ],
  questions: [
    {
      key: 'who',
      question: { ko: '데이비드는 어떤 사람이야?', en: 'Who is David?' },
      answer: {
        ko: '시즌 1 · 1화 줄거리 기록에 따르면, 데이비드는 아라사카 아카데미에 다니며 빠듯한 형편 속에서도 학교에 다니는 학생입니다. 비싼 소프트웨어 업데이트를 감당하기 어려워 불법 소프트웨어를 쓰고, 학교에서는 괴롭힘을 당합니다.',
        en: 'According to the Season 1, Episode 1 plot record, David Martinez is a student at Arasaka Academy in Night City. He struggles with the cost of school and is bullied by a wealthy classmate; his mother, Gloria, works as an EMT to support his education.',
      },
      evidence: {
        ko: [guideBlock('character-graph'), guideBlock('timeline')],
        en: [guideBlock('character-graph')],
      },
    },
    {
      key: 'spoiler',
      question: {
        ko: '루시는 앞으로 데이비드와 어떤 사이가 돼?',
        en: 'What will Lucy and David become to each other?',
      },
      answer: {
        ko: '시즌 1 · 1화까지는 루시와 데이비드가 어떤 사이가 되는지 나오지 않습니다.',
        en: 'What Lucy and David will become to each other does not come up in the story through Season 1, Episode 1.',
      },
      evidence: { ko: [], en: [] },
    },
  ],
}
