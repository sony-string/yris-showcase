# yris-chatbot-api

회차 추론 챗봇 서버. 사용자가 기억나는 장면을 말하면 관련 회차 번호(시즌·회차)를 최대 3개 제안한다.

- 엔드포인트: `GET /v1/episode-recall/quota` · `POST /v1/episode-recall/chats/{chatId}/messages`(즉시 202) ·
  `GET /v1/episode-recall/chats/{chatId}`(진행 중이면 최대 20초 대기) · `GET /health`
- 계약·동작의 정본: `yris-docs/story/fdh-112-회차-추론-챗봇/`의 ARCH §5와 SPEC-FDH-112-api
- 가이드 챗봇(FDH-12)도 같은 프로세스다: `/v1/chat/*` 5개(대화 목록·로딩·질문 `send`·`newChat`·재연결) —
  계약의 정본은 `yris-docs/story/fdh-12-가이드-챗봇/`의 ARCH §5.1
- 빌드·테스트·실행 명령: [CLAUDE.md](CLAUDE.md)
