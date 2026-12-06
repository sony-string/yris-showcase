"""엔진 지표 이름(SPEC-FDH-112-engine §8) — 이름은 여기 한 곳에서만 만든다.

태그에 계정·대화 값을 넣지 않는다(api `safe_tags`가 한 번 더 거른다).
"""

from __future__ import annotations

STAGE_DURATION = "yris.recall.engine.stage.duration"  # 태그 stage·status(ok·error·cancelled), 밀리초
DB_TIMEOUT = "yris.recall.engine.db.timeout"  # 태그 op: fingerprint·corpus·vector·glossary·anime
TOPIC = "yris.recall.engine.topic"  # 태그 topic: related·off_topic
CANDIDATES = "yris.recall.engine.candidates"  # 후보 수 분포(histogram)
RETRY = "yris.recall.engine.retry"  # 태그 call(topic·embed·verify)·reason
CORPUS = "yris.recall.engine.corpus"  # 태그 event: reload·unsupported·oversize

# stage 태그 값
STAGE_CORPUS = "corpus"  # 코퍼스 지문 확인(① 전)
STAGE_CONTEXT = "context"  # 글로서리·작품 제목 조회(① 입력)
STAGE_TOPIC = "topic"
STAGE_EMBED = "embed"
STAGE_SEARCH = "search"  # 캐시 적재 + 벡터 + BM25 + RRF + 회차 묶음
STAGE_VERIFY = "verify"
STAGE_SELECT = "select"
