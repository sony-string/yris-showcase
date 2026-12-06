# Spec: 실시간 채팅과 최근 대화 제공 — 봇 대기 안내 채팅 종류 (bot-notice 슬라이스)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-237-bot-notice |
| 도메인 | BE (봇) |
| 목적 | 시계 봇이 대기 안내 채팅을 안내 종류(`kind: "notice"`)로 보내 최근 50개에 남지 않게 한다 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-237, ARCH-FDH-237 |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-26 |

> - 태스크 키: JIRA FDH-354(FDH-350 하위 작업).
> - 표기: `ARCH LD-n` = ARCH-FDH-237. `FR-n` · `US-n` = PRD-FDH-237. `join-api SPEC` = SPEC-FDH-237-join-api. 대기 안내 채팅 = 시계 봇이 다음 화로 넘기기 직전(또는 마지막 화 끝 보고 직전)에 보내는 안내 한 건(`context/glossary.md`).

---

## 1. 개요 & 범위 (Scope & Links)

- **다루는 범위**: `yris-cowatch-bot` `src/host.ts`의 대기 안내 채팅 전송 본문에 `kind: "notice"`를 더한다. 다음 화 안내와 마지막 화 문구 둘 다다.
- **범위 밖**: 서버의 종류 검증 · 저장 생략(join-api SPEC) · 봇의 다른 동작(방장 보고 · 회차 넘김) · 앞으로의 자동 답글(그때 종류 없이 보낸다 — US-11-3)
- **도메인**: BE — Node.js 봇 프로세스(`yris-cowatch-bot`)
- **연결**: PRD FR-10 · US-11-1 · SC-3 / ARCH §5.1(SEND 본문) · LD-15 · LD-18

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 대기 안내 채팅을 안내 종류로  (→FR-10, US-11-1)
- WHEN 대기 안내 문턱을 넘어 안내를 보낼 때, THE SYSTEM SHALL `/app/rooms/{roomId}/chat`에 본문 `{"text": <문구>, "kind": "notice"}`와 지금처럼 `x-request-id`를 보낸다.
- THE SYSTEM SHALL 다음 화 안내와 마지막 화 문구에 같은 종류를 쓴다.
- IF 서버가 안내를 거절하면(`/user/queue/errors`의 `destination`이 채팅 목적지), THEN THE SYSTEM SHALL 지금처럼 WARN 로그만 남기고 방장 동작을 계속한다.

## 3. 인터페이스 상세 (Interface Detail)

- `RoomHost.sendWaitNotice`의 `publish` 본문만 바뀐다: `{ text }` → `{ text, kind: 'notice' }`. 헤더 · 목적지 · 로그 · `WAIT_NOTICE_SENT` 사건은 그대로다.
- 서버 쪽 규칙(시스템 계정만 `notice` 허용, 저장 안 함, 원소 `t: "notice"`)은 join-api SPEC §2 「메시지 종류」.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 다음 화 안내 | 문턱 통과(`test/wait-notice.test.ts` 기존 시나리오) | 받은 본문 `{text: 다음 화 문구, kind: "notice"}` | (→FR-10) |
| 2 | 마지막 화 문구 | 마지막 회차 문턱 통과 | 본문 `{text: 마지막 화 문구, kind: "notice"}` | (→FR-10) |
| 3 | 거절 | 가짜 서버가 채팅 목적지 오류를 돌려줌 | WARN 1줄, 봇은 계속 방장 보고 | (→FR-10) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

해당 없음 — 저장하는 상태가 없다. 보내는 본문 한 칸만 바뀐다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- 배포 순서: join-api가 먼저 나간 뒤 배포한다(ARCH §11). 이 슬라이스가 먼저 나가도 이전 서버는 `kind`를 읽지 않아 일반 채팅으로 저장할 뿐 거절하지 않는다(본문을 `JsonNode`로 받아 `text`만 읽는다).
- 봇 계정은 시스템 계정이어야 한다(`context/glossary.md` 「시계 봇」 — 봇 하나가 시스템 계정 하나). 회원 계정으로 띄운 로컬 봇은 서버가 안내를 거절해 대기 안내가 보이지 않는다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. `src/host.ts` `sendWaitNotice` 본문에 `kind: 'notice'`  (→FR-10)
- [ ] 2. `test/wait-notice.test.ts` 본문 기대값 갱신 · 마지막 화 본문 검사 추가  (→FR-10)
- [ ] ✅ 체크포인트: `npm test` · `npm run typecheck` 통과

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 연결이 끊긴 채 문턱을 넘음 → 지금처럼 보내지 않는다(`connection.connected` 확인 그대로).
- 서버가 안내를 저장하지 않으므로, 봇이 다시 연결한 뒤 받는 최근 50개에도 자기 안내가 없다 — 봇은 최근 50개를 읽지 않아 영향이 없다.
