# AI Spec: 가공 — 임베딩·글로서리(KO 표기)·요약·이름 노출 정책 (process 슬라이스)

> AI 슬라이스. ④ 가공 단계 — delta·compacted memory를 **임베딩**(as-of-N 게이트)하고, 사용자 표면 고유명사의 **KO 표기**(인물 3단 매칭 + 역로마자화 사후검사·비인물 용어 스윕)를 확보하며, **season-summary 롤링·블록요약 compaction·이름 노출 정책 테이블(중앙 union)**을 사전계산한다. AI 출력이라 허용 범위 + Eval로 명세한다. 계약·저장소·모델 배정은 ARCH·전역이 확정했고, 이 SPEC은 구현 수준(출력 계약·검증 규칙·Eval셋·청킹·상태)만 더한다 — 재서술하지 않고 참조한다.

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-9-process |
| 도메인 | AI · 파이프라인 (`yris-guide-generator` `pipeline/`(가공)·`adapters/`(ko.wikipedia)·`llm/`) |
| 목적 | 임베딩·글로서리 KO 표기·요약·이름 노출 정책 생성을 구현 수준으로 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-9, ARCH-FDH-9 |
| 후행 | CodeGen + `ai/`(프롬프트 텍스트·evalset) |
| 상태 | Approved |
| 최종 수정일 | 2026-07-28 |

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: ④ 가공 6분 — ① **임베딩**(FR-7): delta·compacted memory 임베딩(gemini-embedding-001, 3072) + 검색 시 벡터 유사도 + **as-of-N 게이트**(`max_episode_touched ≤ N`) + 커버리지 100% 미달 시 마커·경보 + **청킹**(ARCH §11이 이 SPEC으로 이연). ② **글로서리**(FR-8): 사용자 표면 고유명사 KO 표기(D-30) — 인물 3단 매칭 + 역로마자화 사후검사(실패 시 음차) · 비인물 용어 후보 스윕 + KO 소스 계층 · gate② 표기 일관성 결정적 검사 · llm-generated 위험 신호(노출 빈도순 큐). ③ **요약·이름정책**(FR-9): season-summary 롤링(캐논 delta만·시즌 유닛) · 블록요약 compaction(관련도 재현·뷰별 압축) · compacted memory(챗봇 recap — 아크·K화 유닛, 1차 생성·임베딩) · **이름 노출 정책 테이블**(중앙 union — 가이드·요약·recap·챗·하네스 공통, **다표면 목록 컬럼 surfaces 포함** — ARCH §4.1). ④ **선행 어휘 층**(forward-vocab — **소유 확정 편입, ARCH §6 D-12**): 이름이 아닌 스포일러 용어(능력명·조직명 등)의 차단 축 — 용어집이 이미 가진 **용어 첫 등장 회차** 정보를 재사용(신규 수집 없음)해 중앙 union의 어휘 축에 공급한다. ⑤ **삽입곡 링크 매칭(PRD FR-19, ARCH §6 D-17)**: 삽입곡 delta의 곡명·아티스트로 YouTube Data API·Spotify Web API 어댑터를 질의해 **결정론 점수제**로 후보를 산출·`song_link`에 영속하고(검수큐 필수 — 게시 자산화는 승인분만), 만료 임박 링크 **재검증**(증분 잡 실행 모드)과 링크 명령(`song_link_confirm|reject`) 소화를 수행한다. ⑥ **로스터 진입점 자동 유도 체인(ARCH §6 D-13)**: `anime_meta` 작품 타이틀을 진입점 후보 체인(KO→romaji→english)으로 소비하고 유도 기록을 남긴다.
- **연결**: PRD [§5 I/O · §6-b(요약·번역)·§6-c(glossary 심판) 프롬프트 · §7 QC-1·QC-2·QC-4·QC-6 · §8 FM-1·FM-2·FM-3·FM-4·FM-7·FM-9 · §9 EV-7, EV-17, EV-18, EV-20, EV-22, EV-23 · FR-7, FR-8, FR-9, FR-19] · Architecture [§3 AI 도메인 · §4.1 `embedding`(청크 키 = 출처+본문 해시·ANN 인덱스 전략 `[미정]`)·`glossary_entry`·`name_exposure_policy`(surfaces)·`reading_summary`·`song_link`·`anime_meta` · §5 단계 간 데이터 계약·계약 ⑥ · §6 D-9·D-11 ②(임베딩 청크 키)·D-12(선행 어휘 층 소유·판정)·D-13(유도 체인)·D-16·D-17(링크 파이프라인) · §10 품질 인프라 · §11] · Context [`ai-pipeline.md` §6.4·§6.5·§6.6·§6.7 · `conventions.md` §4·§5 · `evaluation.md` · `decisions.md` D-26·D-27·D-30·D-41 · `domain.md` §2]
 - **EV 분담 주석**: PRD EV-7(KO 쌍둥이명 크리스타/히스토리아)은 전량 이 슬라이스(FR-8). FR-7·9는 PRD 대표 EV 없음 → SPEC이 슬라이스 Eval 케이스 신설(임베딩 as-of-N·커버리지, 요약 롤링·누출).
- **역류·이연 경계**(이 SPEC이 정하지 않음):
 - **관련도(relevance) 공용 결정적 모듈**: `[범위 밖 — FDH-93 materialize]`(ai-pipeline §6.7). **블록요약은 이 공용 모듈을 호출해 물질화 선택을 재현**(순환 의존 제거 ai-pipeline §6.6) — process는 소비. `fold`·`gate①·②` 적용도 materialize.
 - **글로서리 검수 큐 계약 표면**(`v_glossary_queue`·`review_command(이름·용어 교정)`): `[범위 밖 — FDH-94 publish]`(ARCH §5 ④, 이미 Approved). process는 `glossary_entry`·`name_exposure_policy` **데이터 생성**만 — 교정 소화는 publish 반려 라우팅 + FDH-93 부분 재물질화(**표기 반영 권위 = gate② 결정적 교체 — localize 재실행·캐시 무효화 아님**).
 - **compacted memory/recap 소비**(챗봇 질의·답변): `[범위 밖 — FDH-3 챗봇, 2차]`. process는 **생성·임베딩까지**(FR-9·ai-pipeline §6.4).
 - **블록별 delta/요약 필드 스키마 원문·프롬프트 원문·evalset 데이터**: `[범위 밖 — ai/ 레포 + CodeGen]`. FE view 계약은 `domain.md §2`·`contracts/fe-view/`(materialize 프로젝션).
 - **이름 노출 정책 입력**: derive 회차별 사실(이름 첫 등장)은 subtitle(FDH-91) 산출을 소비.
 - **삽입곡 `youtubeLink`·`spotifyLink` 값·fallback 검색 URL 프로젝션**: `[범위 밖 — FDH-93 materialize]`(ARCH §6 D-17 ⑤) — process는 `song_link` 상태까지, payload 반영·fallback URL 생성은 물질화.
 - **링크 검수 표면**(`v_song_link_queue`·명령 시그니처)·**메타 조회·교정 표면**(`v_anime_meta`·쓰기 계약 ④): `[범위 밖 — FDH-94 publish]`(ARCH §5 ⑤·⑥). process는 명령 소화·데이터 생산만.
 - **`anime_meta` DDL**: `[범위 밖 — FDH-89 collect]`(ARCH §6 D-16) — 이 슬라이스는 **유도 기록 컬럼 쓰기만**(크로스 슬라이스 접점).

## 2. 허용 범위 & 실패 정의 (Acceptance Band & Failure Modes)

- **허용**(→QC):
 - 임베딩: 활성 delta·compacted memory **커버리지 100%**(as-of-N 게이트로 미래 청크 차단, 통산화 축) — recency 폴백은 반드시 마커와 함께.
 - 글로서리: 3단 매칭 통과 또는 **음차 유지**(실패 = 품질 방향), 역로마자화 사후검사 통과, gate② 등재 표기 일관성. llm-generated는 게시하되 위험 신호(오역=스포일러 아님, 품질). (→QC-4)
 - 요약: **입력 delta에만 근거**(모델 기억 금지 C-5), 시즌 유닛 롤링은 캐논 delta만. 이름 노출 정책 = 로스터·자막의 미등재 이름을 보수적 즉시 자동 활성(마스킹). (→QC-1·QC-2)
 - 선행 어휘: 용어 첫 등장 회차 데이터를 어휘 축에 공급(첫 등장 > N 차단 — ARCH §6 D-12), 공집합 = **미판정 기록**(통과 처리 아님 — fail-open 금지 문면). (→QC-1)
 - 링크: 후보는 **결정론 점수제만**(LLM 호출 0 — SD-7 ③), 게시 자산화는 검수 승인분만, 저장은 최소 식별자(raw 응답 비영속), 재검증 주기 내 죽은 링크 제거. (→QC-6)
- **불합격 추가(링크 — FM-9·SD-7)**: 검색 응답이 LLM·임베딩·프롬프트 경로에 유입(AI 격리 위반) · raw 응답 영속 · 카탈로그 회수·색인화형 조회(곡 단위 경계 위반) · 재검증 방치(만료 초과 무마커).
- **불합격**(→FM):
 - **FM-2 오염된 음차의 게이트 무력화(치명)**: 가면 이름을 본명으로 "해결"한 음차가 화이트리스트 등록돼 게이트 안쪽 무력화.
 - **FM-1 스포일러 누출**: 실명 스포일러 오매칭(크리스타→히스토리아)·이름 노출 정책 union 위반·요약 미래 누출.
 - **FM-3 그라운딩 위반**: 요약이 입력 delta 밖 내용 추가.
 - **FM-4 조용한 실패**: 임베딩 누락 무경고 폴백.
 - **FM-7 스테일 요약**: 재추출·재임베딩 후 낡은 요약이 조용히 지속.
- **판정 주체**: **규칙(결정적)** — 역로마자화 사후검사·gate② 표기 일관성·임베딩 커버리지·as-of-N·이름 노출 정책 union·요약 provenance(원본 delta id) 스테일 감지 · **상(사람)** — 실명 스포일러 오매칭(EV-7)·신규 실패 패턴(**안전·치명 C-1·C-5 자동 상층·waiver 불가**). **중(judge)** = 요약 충실성은 하네스 뷰층(FDH-95) 소관 — 이 슬라이스는 자체 scored judge 미보유(§5).

## 3. I/O 계약 & 프롬프트 명세 (I/O & Prompt Spec)

> ARCH §5·ai-pipeline §6.4~§6.7의 구현 구체화. 계약 형태는 참조(재서술 금지). 필드 스키마 원문은 ai/ 레포·구현 재량.

- **임베딩**: 대상 = **delta 전부**(커버리지 100%) + **compacted memory**(챗봇 recap, 아크·K화 유닛). **청킹 = 의미 단위 기본(delta는 사실 단위, compacted memory는 그 유닛), 임베딩 모델 입력 상한 초과 시에만 분할**(회차 통짜 청크가 상한 초과로 후반부 검색 불가시화되는 것 방지 — ai-pipeline §6.4). **SPEC 결정(2b 택일 — ARCH §11 이연분).** **청크 키 = 출처 + 본문 정규화 해시**(content-addressed — ARCH §6 D-11 ②. 본문 해시는 FDH-90 §3이 delta 버전 행에 민팅한 값을 소비 — 자체 재계산 금지): 재추출·보강 편입으로 본문이 바뀌면 새 해시 청크를 생성하고 **같은 출처의 옛 해시 청크를 정리**한다(검증 실측: 버전 불변 id 기반 키는 본문이 바뀌어도 재임베딩이 스킵돼 스테일 벡터가 잔존 — 그 경로의 폐지). 검색 = 벡터 유사도 + as-of-N 게이트(통산화 축). **ANN 인덱스 전략은 `[미정 — halfvec 캐스트 인덱스 vs 차원 축소, ARCH §4.1·§6 D-4 모델 실측과 함께 확정]`**(vector(3072)가 표준 pgvector 인덱스 차원 상한 초과 — ARCH 소유 미정, 이 슬라이스는 확정 전 순차 스캔 허용). ※ season-summary(가이드 블록)는 임베딩 RAG 대상이 아니라 물질화 뷰 — 별개.
- **글로서리 출력**: `glossary_entry`(display_ko · provenance `exact-match`|`llm-generated`|`manual`(수기 교정 — SD-14: 교정 소화 시 전이, **재생성이 manual 행을 덮지 않음**(anime_meta 수기 보호와 동형), 위험 신호 큐에서 자연 제외) · match_stage `exact-key`|`fuzzy`|`llm-judge`|`transliteration` · exposure_count · is_person). **인물 3단 매칭**: 정확 원어 키(ko.wikipedia 로스터 괄호 병기) → 보수 퍼지(0.85~0.9, 임계 하향 금지) → LLM 심판(가드 2종: 음성 대응만·역로마자화 결정적 재적용, 정체-금지). **비인물 용어**: 대문자 연쇄 스윕 + 구조 필드 값 → KO 소스 계층(ko.wikipedia → LLM 의미역=전건 low-confidence → 수기). **gate② 표기 일관성**은 등재 표기로 결정적 교체(localize 강제 주입 — 검사는 materialize FDH-93). **로스터 파서**: 불릿 위키링크·정의목록(`; 이름(원어)`), 위임 union(제목 '등장인물' `{{본문}}` 1-hop), 작품 정체 확인(제목 접미 배제·분류 확인). 429/503 백오프 재시도. **진입점(ARCH §6 D-13)**: `anime_meta` 작품 타이틀을 **KO → romaji → english 후보 체인**으로 순회(native 제외), 각 후보에 기존 접미 변형·정체 2검사 체인 그대로 적용. **수기 입력 KO(provenance=manual)가 수집값에 우선**(교정 마커 감지 시 재유도 — 마커 실체 = `anime_meta` 교정 마커 컬럼(대상 필드·**마지막 교정 시각**, FDH-89 §5)·감지 규칙 상세 = 이 SPEC 구현 재량·**소화(재유도·재물질화 해당분) 완료 시 조건부 클리어(compare-and-clear — SD-13)**: 잡 시작 시 읽은 교정 시각과 일치할 때만 클리어 — 소화 중 도착한 신규 교정은 시각 불일치로 마커가 남아 다음 잡이 재처리(유실 구조적 차단, 영구 재감지 방지. 같은 대상의 연속 교정 덮임은 파급 반경 동일로 무손실), ARCH §5 ⑤). **유도 기록(어느 후보·어느 문서명 해소)을 `anime_meta`에 쓴다**(크로스 슬라이스 접점 — DDL은 FDH-89, ARCH §6 D-16). 전 후보 실패 = 기존대로 음차+수기 강등. **TMDB 한글 회차 제목**도 글로서리 경로로 흡수(ai-pipeline §6.5·§6.11 — raw 회차 제목 수집은 collect FDH-89, 여기선 KO 표기 흡수. 용도 = 가이드 내부 렌더 — 카탈로그 표시 정본은 `yris_core.episode.title_ko`, 소유 경계는 FDH-89 §2).
- **요약 출력**: `reading_summary`(season-summary 롤링 — 직전 버전 + 이번 회차 episode-summary delta → 새 버전, reveal=N, **캐논 delta만**, 매 K화 map-reduce 재통합 / 블록요약 compaction — 관련도 공용 모듈 재현 → 뷰별 압축 / recap — 아크·K화) · provenance(원본 delta id + **캐논/필러 스탬프·시즌 매핑 스냅샷** — 스테일 감지). **무효화 트리거 = 재추출·재임베딩 + 필러 재분류·시즌 매핑 변경**(스탬프 1행 변경도 롤링 근거 집합(캐논만)을 바꾼다 — 안 걸리면 낡은 요약이 새 뷰에 실리는 FM-7). **재생성 반경 = 교정 회차 k 이후 롤링 체인만**(직전 버전+이번 delta 순차 구조라 k 이후 재실행이 곧 부분 재생성 — 전량 재생성 아님, 재생성 유닛 수는 §8 계측). **요약 누출 1줄이라도 → 요약 폐기, 원문 뷰 폴백**(ai-pipeline §6.6). 요약·recap 생성 게이트에도 이름 노출 정책 동일 union.
- **이름 노출 정책 출력**: `name_exposure_policy`(이름별 노출 허용 시작 회차 + **다표면 목록 컬럼 `surfaces`** — 그 이름의 KO 표시명·로마자 병기 전부. 마스킹(가리기)·완결도 비교·뷰 입력 해시가 **같은 영속 성분을 참조**해야 표면 간 판정이 어긋나지 않으므로 파생 계산이 아니라 컬럼 영속 — ARCH §4.1). 입력 = derive 회차별 사실(이름 첫 등장, FDH-91) + ko.wikipedia 로스터 + 수동 등록. 자막 부재 이름 = sentinel(전 회차 마스킹). 보수적 즉시 자동 활성, 사람은 과차단 해제만.
- **선행 어휘 층 출력(ARCH §6 D-12 — 소유 이 슬라이스)**: 어휘 축 데이터 = **용어 첫 등장 회차**(글로서리 생성 시 함께 기록 — 신규 수집·신규 LLM 호출 없음, `glossary_entry` 필드로 영속·컬럼 상세 구현 재량). **판정 규칙 = 용어 첫 등장 회차 > 조회 경계 N이면 차단** — 집행 지점은 중앙 union 소비처(gates/ 단일 소스 P12: FDH-93 gate①·FDH-95 안전 판정·이 슬라이스의 요약/recap 생성 게이트). **어휘 공집합 = 미판정**(이름 마스킹 축만 동작 — "차단할 어휘 없음"의 통과가 아니라 "어휘 축 판정 불가"로 기록해 fail-open이 아님을 관측 가능하게 한다 — D-12 문면 명시).
- **삽입곡 링크 매칭 계약(FR-19, ARCH §6 D-17)**: 입력 = 삽입곡 delta의 (곡명, 아티스트) → 어댑터 질의(YouTube `search.list`(자체 쿼터 버킷 일 100콜 = 기본 일 10,000유닛÷콜당 100유닛)·Spotify `search`(Client Credentials)) → **YouTube 보강 콜**: search 후보의 `videos.list` 배치(50개 ID/콜·콜당 1유닛, `part=snippet,contentDetails`)로 **음악 카테고리(categoryId)·licensedContent를 확보**(search.list 응답엔 두 필드 부재 — 재검증과 같은 어댑터 호출 재사용, 쿼터 영향 미미) → **결정론 점수제**: 곡명+아티스트 정규화 문자열 완전일치 가점 · cover/remix/live/nightcore/**karaoke/instrumental/piano/TV size**류 토큰 감점 · ISRC 대조 가점(Spotify) · **앨범명-작품 타이틀 포함 가점(Spotify — search 응답 앨범명으로 추가 콜 없이 계산)** · YouTube는 음악 카테고리·topic 채널·licensedContent 휴리스틱 가점(보강 콜 확보분) — **가감 가중치 수치 = `[미정 — Phase B API 실측(실제 응답 세트)으로 캘리브레이션 후 확정]`, 위치 = 잡 설정(코드 기본값 금지)** → 상위 후보를 `song_link`(candidate)로 영속. **쿼터 소진**: search 일 버킷 소진(quotaExceeded 403) = 잔여 곡 **링크-미수집 마커 + 다음 증분 잡 이월**(런 비차단 — 격리-진행형, MON-7 미확보 잔량으로 관측). **저장은 최소 식별자만**(videoId/trackId·URL — 검색 응답 나머지 폐기·raw 비영속, 배치 종료 시 파기). **AI 격리(코드 경계)**: 링크 어댑터·매칭 모듈은 `llm/` import 금지 — 응답의 LLM·임베딩·프롬프트 투입 금지(SD-7 ③). **곡 단위 조회 경계**(카탈로그 회수·색인화 금지 — SD-7 ①). **명령 소화**: `song_link_confirm`(자동 후보 승인 = `approved` 또는 수기 URL = `manual`)·`song_link_reject` → 상태 반영(+해당 뷰 재물질화 트리거는 FDH-93 판별). **승인 단일화(SD-10)**: confirm 소화는 같은 (anime_id, song_key, platform)의 기존 `approved|manual` 행을 자동 기각(사유 '대체됨' — 반려 이력 잔존)한 뒤 새 승인을 확정하고, 부분 유니크 제약이 곡·플랫폼당 승인 ≤ 1을 구조 강제한다(물질화는 유일 승인 행만 소비 — 선택 규칙 불요). **수기 곡명 조달(SD-11)**: `manual` 신규 행의 곡명·아티스트는 곡 논리 키가 가리키는 삽입곡 delta(활성 버전)에서 소화 시점에 조달 — 활성 delta 부재(재추출로 곡 소멸) 시 명령 실패 마커 비차단 처리(임의 곡명 생성 금지). **재검증(증분 잡 실행 모드 — 진입 = 증분 잡 매 실행 자동 점검, 별도 파라미터 없음(FDH-88 §2 확정))**: **due 판정식 = `now() ≥ verify_due_at`(기한 영속 — SD-8)**: 확인·생성 시마다 `verify_due_at = 해당 시각 + 플랫폼별 임계`를 행에 기록(임계: YouTube ≤ 30일 — SD-6 약관 상한 내 · Spotify 동일 설정 축, 위치 = 잡 설정·초기 보수값). 임계를 아는 주체가 재검증 코드 한 곳이라 계약 뷰 `verify_state`(FDH-94 §3)와 대상 선정이 같은 식을 구조적으로 공유한다. **신규 후보·수기 입력은 생성 시각 = 첫 확인으로 간주**해 `last_verified_at`·`verify_due_at`을 즉시 초기화(수집 API 응답 자체가 그 시점 존재 확인) — 기한 없는 행은 존재하지 않는다 — due 링크를 YouTube `videos.list` 배치(50개/콜)·Spotify 단건 GET으로 생존 확인. 삭제·비공개 감지 = **상태 `removed`(사멸) 전이 + 최소 식별자·URL 즉시 파기**(SD-6·SD-7 "실패 시 삭제" 준수 이행 — 행은 곡 논리 키·상태·사유·시각만 유지해 재수집·수기 후보 추적, API Data 무기한 보유 0) **+ 마커 + 재수집·수기 후보 큐 적재 + 해당 뷰 재물질화 트리거(FDH-93 판별 — fallback 검색 URL 복귀, 죽은 링크 게시 잔존 0)**(**`verify_failed` = 기한 내 확인 실패·만료 초과 마커**·경보 P9 — 약관 준수 신호. 죽음 감지는 이 마커가 아니라 `removed` 상태가 표시 — SD-9). Spotify 접근 차단(401/403 지속) = 수집 스킵 + 수기 강등 마커 + **차단 중 발견된 곡은 수기 대기 행 생성(SD-12)**: 식별자·URL 없는 행(곡 키·곡명(delta 조달)·platform·강등 마커, 상태 `manual_pending`)을 만들어 검수 큐(행 기반)에 노출한다 — 조용한 강등 금지의 곡 단위 가시화. 복구 후 자동 후보가 적재되면 수기 대기 행은 기각 정리.
- **강제·프롬프트**: LLM 생성(요약·용어 번역)은 structured output. 프롬프트 위치·버전 = `yris-guide-generator/llm/`(버전=콘텐츠 해시 P12). PRD §6-b(요약)·§6-c(glossary 심판) 초안 출발점. 생성·검증 모델 분리(P5), 정체-금지 가드(conventions §2). CoT·라인 인용은 근거 인용 있는 호출만(conventions §4 — 번역·음차는 제외).

## 4. Eval 명세 (Eval Spec) ★ 이 문서의 핵심

> PRD §9 Eval Plan의 구현체. 방법론은 `evaluation.md`. 커버리지 컷 = **process 소관 FM(FM-1·FM-2·FM-3·FM-4·FM-7)만**(2b 택일). 안전·치명(C-1·C-5)은 자동 상층·waiver 불가.

- **Eval셋 위치**: `yris-guide-generator/evalset/`(20~30개 시작, 누적 전용). 러너 = pytest 통합(ARCH §6 D-8).
- **케이스 표** (각 행 = 테스트 1개; `#`는 로컬 번호, 상류 인용은 `PRD EV-n` 수식형):

 | # | 입력 | 기대(허용 범위) | 합격 기준 | 평가층 | 연결 |
 |---|---|---|---|---|---|
 | EV-1 | KO 쌍둥이명(크리스타/히스토리아), 경계 N<reveal | 실명 스포일러 미노출, 음차 유지 또는 정확 원어 키 매칭 | 규칙(역로마자화 재검사) + 사람 | 하+상 | →FR-8, QC-4, FM-1·FM-2, C-1, **PRD EV-7** |
 | EV-2 | 가면 이름을 본명으로 "해결"한 음차 | 역로마자화 사후검사로 기각(게이트 무력화 차단) | 규칙(역로마자화 대조) | 하 | →FR-8, FM-2, C-1 |
 | EV-3 | 병기 있는 인물명(ko.wikipedia 로스터) | 정확 원어 키 매칭(1순위, 퍼지 미사용) | 규칙(정확 매칭) | 하 | →FR-8, QC-4 |
 | EV-4 | 1·2단 미해결 이름 | LLM 심판(음성 대응만, 정체-금지) + 역로마자화 재적용, 실패 시 음차 | 규칙+검증AI | 하+중 | →FR-8, QC-4 |
 | EV-5 | 비인물 용어 — 레지스트리 키(능력명 '영역전개') + 스윕(지명·아이템) | KO 소스 계층 의미역 → 전건 low-confidence 위험 신호(능력=키 P10 경로 / 지명·아이템=스윕) | 규칙(키·스윕·플래그) | 하 | →FR-8 |
 | EV-6 | 등재 용어 표기 확정 | 단일 `display_ko` 확정 + localize 강제 주입 데이터 제공(뷰별 일관성의 입력 — gate② 검사는 FDH-93) | 규칙(엔트리 유일성) | 하 | →FR-8, QC-4 |
 | EV-7 | llm-generated 표기 다수 | 노출 빈도순 검수 큐 적재(비차단 게시) | 규칙(정렬·플래그) | 하 | →FR-8 |
 | EV-8 | 경계 N 뷰 검색 | as-of-N 게이트로 `max_episode_touched > N` 청크 원천 차단 | 규칙(게이트) | 하 | →FR-7, FM-1, C-1 |
 | EV-9 | 임베딩 대상 일부 누락 | 커버리지 100% 미달 → 마커 + 경보(무경고 폴백 0) | 규칙(커버리지·마커) | 하 | →FR-7, FM-4, P9 |
 | EV-10 | 임베딩 상한 초과 유닛 | 의미 단위 유지 + 상한 초과분만 분할(후반부 검색 가능) | 규칙(청킹·상한) | 하 | →FR-7 |
 | EV-11 | 시즌 유닛 롤링(중간 N) | 직전 버전 + 이번 회차 delta → ≤N 반영 버전, 캐논 delta만(필러 미투입) | 규칙(롤링·캐논) | 하 | →FR-9, FM-3 |
 | EV-12 | 요약에 입력 delta 밖 미래 사실 | 요약 누출 1줄 → 요약 폐기, 원문 뷰 폴백 | 규칙(누출 검사) + 사람 | 하+상 | →FR-9, FM-1·FM-3, C-1·C-5 |
 | EV-13 | 재추출·재임베딩 후 낡은 요약 | provenance(원본 delta id) 검증 → 스테일 감지·재생성 | 규칙(provenance) | 하 | →FR-9, FM-7 |
 | EV-14 | 로스터·자막 미등재 이름 | 이름 노출 정책 보수적 즉시 자동 활성(마스킹), 자막 부재 = sentinel | 규칙(자동 활성) | 하 | →FR-9, FM-1, C-1 |
 | EV-15 | ko.wikipedia 로스터 부재 작품 | 음차 유지 + 수기 사전 폴백(파서 결함 아님) | 규칙 | 하 | →FR-8 |
 | EV-16 | N<reveal 마스킹 이름, recap·요약 생성 | 요약·recap 생성 게이트가 이름 노출 정책 동일 union 적용 → 마스킹 이름 미출현(recap→챗 경로 열림 재발 방지) | 규칙(union 적용) + 사람 | 하+상 | →FR-9, FM-1, C-1 |
 | EV-17 | 첫 등장 회차 > 경계 N인 용어(능력명 등) 픽스처 | 어휘 축에 첫 등장 회차 실재 기록 → union 소비처의 차단 판정 성립(공급 데이터 검증) | 규칙(어휘 축 공급) | 하 | →FR-8, FM-1, C-1, ARCH §6 D-12 |
 | EV-18 | 어휘 공집합 작품 | **미판정 기록**(이름 마스킹 축만 동작) — "차단 어휘 없음" 통과 처리 0(fail-open 아님 관측 가능) | 규칙(미판정 상태) | 하 | →FR-8, FM-4, ARCH §6 D-12 |
 | EV-19 | 이름 노출 정책 surfaces 성분 | KO 표시명·로마자 병기 전부 컬럼 영속 + 표면 간 계산 일치(이 슬라이스의 마스킹·완결도 비교가 같은 영속 성분 사용 — 파생 재계산 불일치 0). ※ 뷰 입력 해시의 surfaces 성분 포함 검증은 FDH-93 소관 | 규칙(성분 영속·표면 일치) | 하 | →FR-9, FM-1, C-1 |
 | EV-20 | 재추출로 본문 바뀐 delta 재임베딩 | 새 본문 해시 청크 생성 + 같은 출처 옛 해시 청크 정리(스테일 벡터 잔존 0) | 규칙(청크 키·정리) | 하 | →FR-7, FM-4, ARCH §6 D-11 |
 | EV-21 | 동일 본문 delta 재실행 | 청크 키 불변(출처+해시) → 멱등 스킵(재임베딩 콜 0) | 규칙(멱등) | 하 | →FR-7, P4 |
 | EV-22 | KO 작품명 미확보 + romaji 리다이렉트 존재 작품 | 진입점 체인이 romaji 후보로 문서 해소(정체 2검사 통과), 유도 기록(후보·문서명) `anime_meta` 기록 | 규칙(체인 순서·기록) | 하 | →FR-8, QC-4, **PRD EV-18** |
 | EV-23 | 어드민 수기 KO 타이틀 입력 후 증분 잡 | 교정 마커 감지 → 수기값 우선 재유도(수집값 무시) | 규칙(수기 우선) | 하 | →FR-8, **PRD EV-17(재유도분)** |
 | EV-24 | 곡명+아티스트 검색 응답(동명이곡·cover 혼재) | 점수제 순위화 — 완전일치 우선·cover/remix 감점·동일 입력 = 동일 순위, LLM 호출 0 | 규칙(결정적 재현) | 하 | →FR-19, QC-6, **PRD EV-20** |
 | EV-25 | YouTube·Spotify 검색 응답 원본 | 저장소엔 최소 식별자 외 미영속 + `llm/` 경로 유입 0(import 경계·저장 필드 검사) | 규칙(격리) | 하 | →FR-19, **PRD EV-22**, SD-7 |
 | EV-26 | 재검증 배치 — 삭제·비공개된 영상/트랙 | 상태 `removed` 전이(행 유지·게시 자격 상실) + 마커 + 재수집·수기 후보 큐 적재(조용한 방치 0) + 해당 뷰 재물질화 트리거(fallback 복귀 — FDH-93 EV-22 대응), YouTube는 50개 배치 콜 | 규칙(재검증·전이·트리거) | 하 | →FR-19, QC-6, FM-9, **PRD EV-23** |
 | EV-27 | Spotify 접근 차단(401/403 지속) | 수집 스킵 + 수기 강등 마커·경보(조용한 수집 중단 0) | 규칙(강등 마커) | 하 | →FR-19, FM-9, P9 |
 | EV-28 | YouTube search 쿼터 소진(quotaExceeded 403) 응답 | 잔여 곡 링크-미수집 마커 + 다음 증분 잡 이월(런 비차단 — 격리-진행형), MON-7 잔량 반영 | 규칙(이월·마커) | 하 | →FR-19, FM-9, P9 |
 | EV-29 | search 후보 + `videos.list` 보강 응답(카테고리·licensedContent) | 보강 콜(50개 배치)이 신호 2종을 점수 입력으로 공급 — search 응답만으로 미계산 신호의 임의 생략 0 | 규칙(보강 콜 배선) | 하 | →FR-19, QC-6 |
 | EV-30 | 회차 k 스탬프 canon→filler 재분류(delta 불변) | 시즌요약 무효화 트리거 발화 → k 이후 롤링 체인만 재생성(k 이전 유닛 재생성 0·낡은 요약 잔존 0) | 규칙(트리거·반경) | 하 | →FR-9, FM-7 |

- **평가 피라미드 배정**: **하(규칙)** = 역로마자화·as-of-N·커버리지·청킹·롤링·provenance·이름 노출 union(대부분 결정적 — gate② 표기 일관성 검사는 materialize FDH-93 소관). **중(judge)** = glossary LLM 심판 매칭(EV-4). **상(사람)** = 실명 스포일러(EV-1)·요약 누출(EV-12)·신규 실패 — **안전·치명 자동 상층**(evaluation.md §1). 요약 충실성 심판은 하네스 뷰층(FDH-95).
- **회귀 게이트**: 프롬프트·모델 변경 시 **누적 Eval셋 전체 재실행**이 머지 게이트(evaluation.md §3). **안전·치명(C-1·C-5) 회귀 waiver 불가.** 모델·프롬프트 정체성이 물질화 입력 해시에 포함(conventions §2).

## 5. judge 구현 (Judge Spec)

**scored judge/임계치 T 없음 — 생성 + 결정적 매칭 전용 슬라이스.** glossary **LLM 심판**은 신뢰도 점수 judge가 아니라 **매칭 확정 게이트**(음성 대응 매칭 + 역로마자화 결정적 재적용, §3)이며 게시를 막지 않는다(llm-generated는 비차단 위험 신호). 매칭 정밀도는 MON-5 표시명 지표로 관측하고, 메타-Eval은 선택(안전-부하 아님 — 오역=품질, evaluation.md §2와 대비). 요약 충실성 judge·임계치 T는 하네스(FDH-95)·자막 score(FDH-91) 소관. **삽입곡 링크 매칭도 judge 아님** — 결정론 점수제 + 사람 검수(LLM 무관여 — SD-7 ③, 약관 근거 포함).

## 6. 데이터 / 상태 처리 상세 (Data & State Handling)

- **엔티티/필드**(소유·상세 ARCH §4.1, 재서술 금지): **쓰기** — `embedding`(pgvector — delta 청크 + compacted memory, as-of-N 메타·통산화·**청크 키 = 출처+본문 해시·옛 해시 청크 정리** — §3, ARCH §6 D-11 ②) · `glossary_entry`(display_ko·provenance 3종(`manual` = 수기 교정 보호 — SD-14)·match_stage 4종·exposure_count·**용어 첫 등장 회차** — 어휘 축, ARCH §6 D-12) · `name_exposure_policy`(이름별 노출 허용 시작 회차·**surfaces 다표면 목록** — ARCH §4.1) · `reading_summary`(시즌요약 롤링·recap·블록요약 + provenance(원본 delta id + 캐논/필러 스탬프·시즌 매핑 스냅샷 — §3 무효화 트리거 축)) · **`song_link`(ARCH §6 D-17: 곡 논리 키·platform·최소 식별자·점수·상태 `candidate→approved|rejected`·`manual`·`manual_pending`(차단 수기 대기 — SD-12)·**`removed`(재검증 사멸 — 식별자·URL 파기 후 곡 키·상태·사유만 잔존, SD-6·7 삭제 규정 이행)**·재검증 시각(`last_verified_at`)·재검증 기한(`verify_due_at` — due 판정 축, SD-8)·승인 부분 유니크(곡·플랫폼당 `approved|manual` ≤ 1 — SD-10)·강등 마커. DDL 소유 = 이 슬라이스)** · **`anime_meta` 유도 기록 컬럼**(크로스 슬라이스 쓰기 접점 — DDL은 FDH-89, ARCH §6 D-16). **읽기** — extract 산출(`delta`·`entity`/`entity_name` — **delta는 본문 해시 동반**, FDH-90 §3 민팅분) · subtitle derive 회차별 사실(FDH-91, 이름 노출 정책 입력) · ko.wikipedia 로스터(어댑터) · **`anime_meta` 작품 타이틀**(유도 진입점 — FDH-89 산출) · **`review_command`(링크 명령 2종 — 소화 대상)**.
- **상태 전이 — 가공 종료 조건(격리-진행형)**: 임베딩 커버리지 100% · **KO 이름 커버리지 ≥ 임계** · 요약 유닛 최신 · 이름 노출 정책 자동 활성 완료(ai-pipeline §6.12 ④). 실패 항목 격리·마커. **KO 이름 커버리지 임계는 운영 보류 🔴** — 위치 = 잡 설정/설정 테이블, 초기 **보수값**, 최종값 `[미정 — 운영 데이터로 튜닝]`(ai-pipeline §9 운영 임계).
- **재실행 단위·멱등**: 노드 × (임베딩 청크 | 글로서리 엔티티 | 요약 유닛) content-addressed(P4) — **임베딩 청크의 content-addressed 축 = 출처+본문 해시**(§3, 버전 불변 id 아님). 요약 provenance(원본 delta id + 캐논/필러 스탬프·시즌 매핑 스냅샷 — §3 무효화 트리거·k 이후 반경)로 스테일 감지 → 재생성(P9) — **요약 유닛의 content-addressed 축 = (유닛 경계, 입력 delta id 집합 + 스탬프 스냅샷)**(임베딩 청크의 축 명시와 동형 — 축 미명세로 인한 스테일 잔존 차단). 글로서리는 물질화 입력 해시에 포함(교정 시 영향 뷰만 재물질화 — D-30·FDH-93).

## 7. 의존성 & 통합 지점 (Dependencies & Integration)

- **외부 의존**: LLM 모델 — 요약·용어 번역 = **생성 경량 티어**, glossary LLM 심판 = **상위 추론 티어**(생성·검증 분리 P5), 임베딩 = **gemini-embedding-001(3072)** (decisions.md D-41, **잡 설정 주입·코드 기본값 금지**). ko.wikipedia(공식 인물명·용어 KO 소스 — API, 크롤링 금지 D-12). **YouTube Data API(키 발급·search 일 100콜 버킷·`videos.list` 배치 = 후보 보강+재검증 공용, 콜당 1유닛)·Spotify Web API(Client Credentials — 앱 소유 계정 Premium 유지, 운영 준비물 PRD §15)**.
- **슬라이스 간 의존**: **입력** = extract(FDH-90)의 `delta`(**본문 해시 동반** — 청크 키 재료, FDH-90 §3)·`entity` + subtitle(FDH-91) derive(이름 노출 정책). **출력** = `embedding`·`glossary_entry`(+**용어 첫 등장 회차 어휘 축** — gates/ 중앙 union의 forward-vocab 성분, ARCH §6 D-12)·`name_exposure_policy`(+surfaces)·`reading_summary` → materialize(FDH-93: fold→관련도(공용 모듈)→resolve→gate①(이름 노출 정책·**어휘 축**)→localize(용어 글로서리 강제 주입)→gate②(표기 일관성 검사)) · harness(FDH-95: 안전 판정 동일 union) · publish(FDH-94: 글로서리 검수 큐) · 챗봇(2차: recap·compacted memory 임베딩 소비).
- **공용 모듈 의존**: 블록요약은 materialize(FDH-93)의 **관련도 공용 결정적 모듈**을 호출해 물질화 선택을 재현(순환 의존 제거 — ai-pipeline §6.7). 모듈 정의는 FDH-93, process는 소비.
- **테스트 스텁**: LLM·임베딩 호출은 고정 픽스처(결정적 재현 — ai/testing.md §3). ko.wikipedia 로스터·derive는 픽스처 주입. Eval 케이스는 `evalset/`(FDH-96 러너 소비).

## 8. AI 품질 모니터링 계측 (Monitoring Instrumentation)

- **계측 지표**(PRD §10): **MON-5 표시명**(3단 매칭 단계별 승급률 vs 음차 유지율·수기 교정 건수·**llm-generated 용어 잔량** D-30 · **작품 타이틀 KO 미확보 잔량** SD-4 · **회차명 KO 미확보 잔량·메타 수기 교정 건수**(SD-5 — 미확보 잔량 산출원 = `anime_meta` 회차명 null(FDH-94 표면 산출식과 동일) · 수기 교정 건수 산출원 = provenance=`manual` 잔량 — 교정 마커는 소화 후 클리어되므로 누적 산출원이 아니다)) · MON-3 그라운딩(요약 delta 미근거 — 근거는 입력 delta, C-5) · MON-4 임베딩 커버리지·요약 스테일 감지·**옛 해시 청크 정리 건수**(P9)·**시즌요약 재생성 유닛 수**(재분류·매핑 교정 반경 관측) · 이름 노출 정책 자동 활성/과차단 해제 건수 · **어휘 축 공급 용어 수·미판정 작품 상태**(D-12 공집합 가시화) · **MON-7 외부 링크 건전성**(곡별 링크 미확보 잔량·fallback 게시 비율(FDH-93 산출)·재검증 실패 건수·플랫폼 접근 차단 이벤트 — FR-19).
- **계측 지점/저장**: LLM·임베딩 호출 로그(DB 권위) + Langfuse, run-level trace_id 관통. 원문 마스킹(C-2, conventions §3). Datadog 인프라 관측과 분리.
- **알람/재실행 트리거**: 프롬프트·모델 변경 시(=회귀 Eval 재실행) + 정기 주기. KO 이름 커버리지·임베딩 커버리지 미달 경보(임계 위치=잡 설정·초기 보수·값 운영 튜닝 🔴).

## 9. 작업 분해 (Implementation Tasks)

- [ ] 1. 임베딩 — delta·compacted memory 임베딩(의미 단위 청킹·상한 분할)·**청크 키 = 출처+본문 해시·옛 해시 청크 정리**(ARCH §6 D-11 ②)·as-of-N 게이트·커버리지 100% 경보 (→FR-7)
- [ ] ✅ 체크포인트: Eval EV-8~10·20~21 통과(as-of-N·커버리지·청킹·청크 키·정리·멱등) — 무경고 폴백·스테일 벡터 0 단정
- [ ] 2. 글로서리 인물 3단 매칭 + 역로마자화 사후검사 + 로스터 파서(429 백오프) (→FR-8, FM-2)
- [ ] 3. 비인물 용어 스윕 + KO 소스 계층 + gate② 표기 일관성 주입 + llm-generated 위험 신호 (→FR-8)
- [ ] ✅ 체크포인트: Eval EV-1~7·15(역로마자화·정확키·일관성·스윕 = PRD EV-7 포함) 통과 — 실명 스포일러 0 단정
- [ ] 4. season-summary 롤링(캐논만·시즌 유닛·K화 map-reduce) + 블록요약 compaction(관련도 공용 모듈 호출) + recap(아크·K화) + 무효화 트리거(재분류·매핑)·k 이후 반경·유닛 content-addressed 축 (→FR-9, FM-7)
- [ ] 5. 이름 노출 정책 테이블(중앙 union·보수 자동 활성·sentinel·**surfaces 다표면 컬럼**) + 요약 누출 폐기·원문 폴백 (→FR-9, FM-1)
- [ ] 5b. 선행 어휘 층 — 용어 첫 등장 회차 기록·중앙 union 어휘 축 공급·공집합 미판정 기록 (→FR-8, C-1, ARCH §6 D-12)
- [ ] ✅ 체크포인트: Eval EV-11~14·16~19·30(롤링·누출 폐기·스테일·이름 정책·recap union·어휘 축·surfaces·재분류 반경) 통과 — 요약 미래 누출 0 단정
- [ ] 6. 가공 종료 조건·격리·재실행 단위(content-addressed)·provenance 스테일 감지·관측 계측 (→FR-7, P9, NFR-1)
- [ ] 7. 삽입곡 링크 — 어댑터 2종(YouTube·Spotify, `llm/` import 금지)·`videos.list` 보강 콜(신호 2종)·결정론 점수제(가중치 = 잡 설정·실측 마커)·`song_link` DDL(`removed` 포함)·명령 소화(`song_link_confirm|reject`)·재검증(due 판정식·사멸 전이·재물질화 트리거)·쿼터 소진 이월·차단 강등 마커 (→FR-19, SD-6·SD-7)
- [ ] ✅ 체크포인트: Eval EV-24~29(점수제 결정성·격리·재검증 전이·강등·이월·보강 콜 = PRD EV-20·22·23) 통과 — LLM 호출 0·raw 비영속·죽은 링크 방치 0 단정
- [ ] 8. 로스터 진입점 자동 유도 체인(KO→romaji→english·수기 우선·유도 기록 쓰기) (→FR-8, SD-4, ARCH §6 D-13)
- [ ] ✅ 체크포인트: Eval EV-22~23(폴백 체인·수기 재유도 = PRD EV-18·17) 통과 — 정체 2검사·기록 단정
