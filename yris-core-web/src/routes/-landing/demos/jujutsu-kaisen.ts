import type { DemoCharacter, LandingDemo } from '../landing-demo'
import { guideBlock } from './evidence'

/**
 * 가이드 데모 — 주술회전(운영 animeId 8). 디시 주술회전 갤러리(`joosool`)에서 온 사람에게 보인다.
 *
 * 출처(2026-10-25 조회):
 * - 회차 번호·제목: 운영 `GET /v1/anime/8/episodes?lang=ko|en`.
 * - 스틸: TMDB TV 95479 시즌 1 회차 `still_path`. 2화 대표 스틸은 입가에 피가 보여 같은 회차 추가 스틸
 *   (`/episode/2/images`)로 바꿨다.
 * - 인물·첫 등장 회차·관계선: `GET /v1/anime/8/guide?season=1&episode=1..7&lang=ko|en`의 `character-graph`.
 *   「복합」은 중립으로 그렸다. 7화까지 17명 중 9명만 골랐다 — 6화에 실린 게토 스구루(정체가 반전)와
 *   언급만 되는 인물(옷코츠 유타 등)·1회성 인물을 뺐다.
 * - 관계도 이름: 좁은 화면에서 겹치지 않게 작품 안에서 흔히 부르는 짧은 이름으로 줄였다(가이드는 성까지 쓴다).
 * - 회차 요약 줄: 같은 응답의 `episode-summary.summaryBase[].title` 중 죽음·부활이 드러나지 않는 줄(4·5화의
 *   유지 관련 줄, 6화 「비밀 훈련」 줄은 고르지 않았다).
 * - 챗봇 문답: 운영 가이드 챗봇이 1화 기준으로 질문마다 새 대화에서 낸 답(2026-10-25). 근거는 바탕 답의 것.
 */

const ASSET = 'https://asset.yris.live/character/8/8:character:'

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

export const JUJUTSU_KAISEN_DEMO: LandingDemo = {
  slug: 'jujutsu-kaisen',
  animeId: 8,
  title: { ko: '주술회전', en: 'Jujutsu Kaisen' },
  shortTitle: { ko: '주술회전', en: 'Jujutsu Kaisen' },
  seasonEpisodeCount: 24,
  episodes: [
    {
      episode: 1,
      title: { ko: '양면 스쿠나', en: 'Ryomen Sukuna' },
      stillPath: '/3wymoL9HYpllpFrcD8VCvemktGg.jpg',
    },
    {
      episode: 2,
      title: { ko: '자신을 위해', en: 'For Myself' },
      stillPath: '/arSIhQTCQ8wyHo8gBt1MRiJHec.jpg',
    },
    {
      episode: 3,
      title: { ko: '철골 소녀', en: 'Girl of Steel' },
      stillPath: '/foMCHRzZVfCTvrmfWWeWViBzvZH.jpg',
    },
    {
      episode: 4,
      title: { ko: '주태대천', en: 'Curse Womb Must Die' },
      stillPath: '/7AxWD8EGwgurIeNoS40YidIlbcT.jpg',
    },
    {
      episode: 5,
      title: { ko: '주태대천 -2-', en: 'Curse Womb Must Die -II-' },
      stillPath: '/xXIK0xhHMThQkSkbBMAznaUTubj.jpg',
    },
    {
      episode: 6,
      title: { ko: '비가 온 뒤', en: 'After Rain' },
      stillPath: '/p7iB7X4BBr1vxeIjfeIelKZWaeS.jpg',
    },
    {
      episode: 7,
      title: { ko: '급습', en: 'Assault' },
      stillPath: '/ggoWW4AChFzqNkVNr941EhRqTiX.jpg',
    },
  ],
  summaries: [
    {
      ko: '모두를 구하기 위해 손가락을 삼키기',
      en: 'Swallowing the Finger to Save Everyone',
    },
    { ko: '주술고전 입학', en: 'Admission to Jujutsu Tech' },
    { ko: '세 번째 1학년생과의 만남', en: 'Meeting the Third First-Year' },
    { ko: '사투와 탈출', en: 'Desperate Struggle and Escape' },
    {
      ko: '고죠의 의심과 선배들의 제안',
      en: "Gojo's Suspicion and Upperclassmen's Proposal",
    },
    {
      ko: '주령들의 음모와 죠고의 매복',
      en: "The Curses' Plot and Jogo's Ambush",
    },
    { ko: '영역 전개 시연', en: 'Domain Expansion Demonstration' },
  ],
  // 좌표는 프리렌 데모와 같은 자리를 첫 등장 순서대로 쓴다(겹치지 않는다고 확인된 배치).
  characters: [
    character(
      'yuji',
      { ko: '유지', en: 'Yuji' },
      'yuuji-itadori.8ee287a1387f7988',
      1,
      200,
      150,
    ),
    character(
      'megumi',
      { ko: '메구미', en: 'Megumi' },
      'megumi-fushiguro.727bd621ff18841e',
      1,
      58,
      41,
    ),
    character(
      'gojo',
      { ko: '고죠', en: 'Gojo' },
      'satoru-gojou.e9e8fd18697ff2d4',
      1,
      29,
      195,
    ),
    character(
      'sukuna',
      { ko: '스쿠나', en: 'Sukuna' },
      'sukuna.2f76211b862eb4e4',
      1,
      284,
      250,
    ),
    character(
      'yaga',
      { ko: '야가', en: 'Yaga' },
      'masamichi-yaga.38e120ab3d48a132',
      2,
      371,
      24,
    ),
    character(
      'nobara',
      { ko: '노바라', en: 'Nobara' },
      'nobara-kugisaki.2d24a3e9b8e6d3dd',
      3,
      146,
      5,
    ),
    character(
      'maki',
      { ko: '마키', en: 'Maki' },
      'maki-zenin.887bbe332cce9d1d',
      5,
      108,
      260,
    ),
    character(
      'panda',
      { ko: '판다', en: 'Panda' },
      'panda.243f8b5420a5b5cf',
      5,
      369,
      240,
    ),
    character(
      'jogo',
      { ko: '죠고', en: 'Jogo' },
      'jougo.a6c959603ed017df',
      6,
      284,
      20,
    ),
  ],
  relations: [
    { from: 'megumi', to: 'yuji', lines: [[1, 'neutral']] },
    {
      from: 'megumi',
      to: 'gojo',
      lines: [
        [1, 'neutral'],
        [2, 'affinity'],
      ],
    },
    { from: 'sukuna', to: 'yuji', lines: [[1, 'hostility']] },
    {
      from: 'gojo',
      to: 'yuji',
      lines: [
        [1, 'neutral'],
        [2, 'affinity'],
      ],
    },
    { from: 'yaga', to: 'gojo', lines: [[2, 'neutral']] },
    { from: 'yaga', to: 'yuji', lines: [[2, 'neutral']] },
    { from: 'nobara', to: 'yuji', lines: [[3, 'neutral']] },
    { from: 'megumi', to: 'nobara', lines: [[3, 'neutral']] },
    { from: 'maki', to: 'megumi', lines: [[5, 'neutral']] },
    { from: 'maki', to: 'nobara', lines: [[5, 'neutral']] },
    { from: 'megumi', to: 'panda', lines: [[5, 'neutral']] },
    { from: 'nobara', to: 'panda', lines: [[5, 'neutral']] },
    { from: 'jogo', to: 'gojo', lines: [[6, 'hostility']] },
  ],
  questions: [
    {
      key: 'who',
      question: { ko: '고죠 사토루는 누구야?', en: 'Who is Satoru Gojo?' },
      answer: {
        ko: '시즌 1 · 1화 줄거리와 인물 기록에 따르면 고죠 사토루는 눈가리개를 한 주술고전 소속 인물로, 이타도리 유지에게 비밀 처형이 정해졌다고 알립니다.',
        en: 'In Season 1, Episode 1’s plot record, Satoru Gojo is a blindfolded man affiliated with Jujutsu Tech who questions Yuji Itadori and tells him that his Secret Execution has been set.',
      },
      evidence: {
        ko: [guideBlock('character-graph')],
        en: [guideBlock('character-graph')],
      },
    },
    {
      key: 'spoiler',
      question: {
        ko: '유지는 앞으로 어떻게 돼?',
        en: 'What happens to Yuji later?',
      },
      answer: {
        ko: '시즌 1 · 1화 줄거리에서는 유지가 료멘 스쿠나의 손가락을 삼킨 뒤 스쿠나를 억누르고 몸의 통제권을 되찾았으며, 비밀 처형이 정해졌다고 나옵니다. 그 이후 유지에게 어떤 일이 생기는지는 이 화까지의 이야기에는 나오지 않습니다.',
        en: 'The Season 1, Episode 1 plot record says Yuji regains control by suppressing Sukuna, and that Gojo tells him a secret execution has been decreed; what happens to Yuji afterward does not come up in the story through that episode.',
      },
      evidence: {
        ko: [guideBlock('character-graph')],
        en: [guideBlock('battle-record'), guideBlock('deduction-board')],
      },
    },
  ],
}
