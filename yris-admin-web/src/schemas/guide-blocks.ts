// STUB(FDH-146): `yris-core-web/src/schemas/blocks/index.ts`의 **이식본**이다 — 어드민 게시
// 대조가 사용자 웹과 같은 렌더러로 그리려면 같은 view 스키마가 필요한데, 두 레포가 갈려 있고
// 공유 패키지가 없어 복사로 둔다. 원본이 바뀌면 여기도 같이 바뀌어야 한다(수기 동기화).
// 원본의 미해결 사항을 그대로 물려받는다: 블록 view의 JSON Schema 정본은
// `yris-guide-generator/contracts/fe-view/`인데 아직 실물이 없다(2026-07-30 실측).
// 회수조건: contracts/fe-view가 서면 **두 레포의 스키마를 함께** 그 정본의 수기 번역으로
// 정렬한다 — 그때 이 복사본도 사라질 자리를 찾는다(D-36 code-first · 수기 Zod).
import { z } from 'zod'

/** 블록 01 — 회차별 요약: 시놉시스 + 전개 비트. */
export const episodeSummarySchema = z.object({
  synopsis: z.string(),
  beats: z.array(z.object({ title: z.string(), description: z.string() })),
})

/** 관계도 상세의 라벨/값 항목 — 항목 라벨(목표·시작 등)은 payload 소유(언어별 게시본). */
const graphFactsSchema = z.array(
  z.object({ label: z.string(), value: z.string() }),
)

/**
 * 블록 02 — 인물 관계도: 노드(인물)·엣지(관계 라벨). 렌더러와 함께 FDH-119 소유.
 * 상세 필드는 전부 optional 가산(SPEC §3.2 — 2026-07-30 시안 확장) — 확장 전 payload가
 * 그대로 유효하다.
 */
export const characterGraphSchema = z.object({
  nodes: z.array(
    z.object({
      id: z.string(),
      name: z.string(),
      // 절대 URL 그대로 소비한다(SD-8 — prepend·변환 없음). 없으면 이름칩 폴백(SD-3).
      imageUrl: z.string().url().nullable(),
      subtitle: z.string().optional(),
      groups: z.array(z.string()).optional(),
      description: z.string().optional(),
      facts: graphFactsSchema.optional(),
    }),
  ),
  edges: z.array(
    z.object({
      source: z.string(),
      target: z.string(),
      label: z.string(),
      // 관계 유형 — 색·범례 매핑 키. FE는 유형 어휘를 해석하지 않는다(등장 순 팔레트 순환).
      type: z.string().optional(),
      subtitle: z.string().optional(),
      description: z.string().optional(),
      facts: graphFactsSchema.optional(),
    }),
  ),
})

/** 블록 03 — 시즌별 요약 카드. */
export const seasonSummarySchema = z.object({
  seasons: z.array(
    z.object({
      seasonNumber: z.number().int().positive(),
      title: z.string().nullable(),
      episodeRange: z.string(),
      description: z.string(),
    }),
  ),
})

/** 블록 04 — 단서 정리: "지금까지 공개된 것만"(게이팅은 payload 생산 시점에 끝났다). */
export const clueBoardSchema = z.object({
  clues: z.array(
    z.object({
      title: z.string(),
      episodeLabel: z.string().nullable(),
      description: z.string(),
    }),
  ),
})

/** 블록 05 — 최근 타임라인. `isCurrent`는 물질화가 N별이라 서버가 찍어 준다("지금 여기"). */
export const recentTimelineSchema = z.object({
  entries: z.array(
    z.object({
      episodeLabel: z.string(),
      title: z.string(),
      description: z.string(),
      isCurrent: z.boolean().optional(),
    }),
  ),
})

/** 블록 06 — 삽입곡 정리(OP/ED/삽입곡). 외부 링크는 시안의 YouTube·Spotify 버튼. */
export const musicReleasesSchema = z.object({
  tracks: z.array(
    z.object({
      role: z.string(),
      title: z.string(),
      note: z.string().nullable(),
      description: z.string().nullable(),
      links: z
        .array(z.object({ label: z.string(), url: z.string().url() }))
        .optional(),
    }),
  ),
})

/** 블록 07 — 세계관 메모. */
export const worldMemoSchema = z.object({
  memos: z.array(z.object({ title: z.string(), description: z.string() })),
})

/** 블록 08 — 전투 기록: 표제 + 라벨/값 행 + 결과 태그. */
export const battleRecordSchema = z.object({
  battles: z.array(
    z.object({
      title: z.string(),
      subtitle: z.string().nullable(),
      episodeRange: z.string(),
      status: z.string().nullable(),
      facts: z.array(z.object({ label: z.string(), value: z.string() })),
      aftermath: z.array(z.string()).optional(),
    }),
  ),
})

/** 블록 09 — 증거/추론 보드: 열(사실·증거·추론·의심) × 카드. */
export const deductionBoardSchema = z.object({
  columns: z.array(
    z.object({
      title: z.string(),
      cards: z.array(z.object({ title: z.string(), description: z.string() })),
    }),
  ),
})

/** 블록 10 — 능력 정리: 표 형태(열 이름 + 행). */
export const abilityTableSchema = z.object({
  columns: z.array(z.string()),
  rows: z.array(z.array(z.string())),
})
