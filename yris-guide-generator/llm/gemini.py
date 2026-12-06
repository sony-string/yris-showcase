"""실 Gemini 클라이언트 — GCP Agent Platform(aiplatform) REST 직접 호출.

**경로·인증은 실증 고정값**(2026-07-29 프로브, 2026-09-22 재검증): 일반 `generativelanguage` 경로는
이 키 계열에서 403이고, 유효 경로는 `aiplatform.googleapis.com/v1/publishers/google/models/{model}:{method}`
+ 헤더 `x-goog-api-key`다. `contents[].role`은 필수다(생략 시 400).

경로에 GCP 프로젝트를 싣지 않는다. 키가 곧 프로젝트다(과금·쿼터는 키를 발급한 프로젝트를 따른다) —
종전 `projects/{project}/locations/global/...` 경로는 키의 프로젝트와 환경변수의 프로젝트가 어긋나면
403이라, 키를 다른 프로젝트에서 재발급할 때마다 태스크 환경변수까지 바꿔야 했다(실측: 새 프로젝트
키로 옛 프로젝트 경로 호출 → `aiplatform.endpoints.predict` 거부, 프로젝트 없는 경로는 두 키 모두 200).

**SDK 대신 httpx 직접 REST**를 쓴다: google-genai는 Vertex 모드에서 ADC/OAuth 경로를 잡고 API 키를
이 호스트에 싣는 조합이 공식 경로가 아니라, 프로브로 검증한 요청 형태를 SDK 내부 규칙에 위임하면
동작 근거가 사라진다. 요청·응답 형태가 얇아(생성 1종 + 임베딩 1종) 직접 호출의 유지 비용도 낮다.

세 경계를 한 모듈이 구현한다(같은 요청 방언을 공유하므로):
  - `llm.client.LlmClient`                    — 산문 단발 `complete`(전송 능력으로만 남는다 —
                                                파이프라인 배선에 주입 자리가 없다)
  - `llm.client_extract.StructuredExtractionClient` — `responseSchema` 강제 `complete_structured`
  - `pipeline.process.ports.EmbeddingClient`  — `:predict` 임베딩

**전송·예산·재시도·시도 관측은 provider 공용**(`llm.transport`)이다. 이 모듈이 소유하는 것은
**요청 형태**뿐이다: 경로 규칙 · 본문 방언(`contents`·`generationConfig`) · 응답에서 텍스트와
계량을 꺼내는 자리 · JSON Schema를 `responseSchema`로 좁히는 규칙.

**관측**: 호출마다 레코드를 sink로 넘긴다 — 본문 탑재 여부와 원문 구간 마스킹은 레코드 생산
(`llm.observation`)이 정한다. 계량은 청구서 축에 맞춘다: 생성은 사고 토큰까지, 임베딩은 응답
항목별 토큰 통계까지 싣는다.
"""

from __future__ import annotations

import json
import re
import time
from collections.abc import Mapping as MappingABC
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from llm.observation import ROLE_EMBEDDING, build_call_record
from llm.transport import HttpLlmTransport, LlmCallFailed, drop_nul

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from llm.observation import LlmObserver

BASE_URL = "https://aiplatform.googleapis.com"
API_VERSION = "v1"
METHOD_GENERATE = "generateContent"
METHOD_PREDICT = "predict"

# 임베딩 배치 상한(요청당 instances 수). 응답 크기·타임아웃을 감안한 보수값이며, 배치 1건이
# 콜 1회다(예산 산정의 단위).
EMBED_BATCH_SIZE = 32

# 임베딩 콜의 관측 목적 식별자(비원문). 전문 반출 표에 없으므로 본문은 실리지 않는다(fail-closed) —
# 임베딩 입력은 코퍼스 전량이라 반출 대상이 아니고, 필요한 것은 계량·좌표뿐이다.
EMBED_PURPOSE = "embedding:predict"


@dataclass(frozen=True)
class GeminiEndpoint:
    """호출 대상 좌표 — 경로 규칙(실증 고정). 키는 헤더로만 나간다.

    모델이 **경로에** 들어간다(OpenAI는 본문에 들어간다) — 공용 전송이 좌표 생성을 이 자리에
    맡기는 이유가 그 차이다. 프로젝트는 경로에 없다(모듈 docstring) — 키 하나가 좌표의 전부다.
    """

    api_key: str
    base_url: str = BASE_URL

    def url(self, model: str, method: str) -> str:
        return f"{self.base_url}/{API_VERSION}/publishers/google/models/{model}:{method}"

    def headers(self) -> dict[str, str]:
        return {"x-goog-api-key": self.api_key, "Content-Type": "application/json"}


def _text_from(body: Mapping[str, Any]) -> str:
    """응답에서 텍스트만 추출 — 후보 0·파트 0은 빈 문자열(호출측이 실패로 판정한다)."""
    candidates = body.get("candidates") or []
    if not candidates:
        return ""
    content = candidates[0].get("content") or {}
    parts = content.get("parts") or []
    # NUL은 어떤 산출에도 내용이 아니고 PostgreSQL이 싣지 못한다 — 경계에서 뗀다(JSON 이스케이프 포함).
    return drop_nul("".join(str(part.get("text", "")) for part in parts))


# provider 사유 값의 꼴 — 닫힌 어휘(대문자 enum 이름)만 싣는다. 자유 문면이 섞이면 원문 비저장 규율상
# 관측 반출 정책을 따로 받아야 하므로, 이 꼴이 아니면 버린다.
_PROVIDER_REASON = re.compile(r"[A-Z][A-Z0-9_]{0,63}")


def _empty_reason(body: Mapping[str, Any]) -> str:
    """빈 응답의 사유 — 프롬프트 차단(`promptFeedback.blockReason`)을 먼저, 없으면 첫 후보의 종료 사유.

    프롬프트 단계 차단은 후보가 아예 없고 사유가 `promptFeedback`에만 있다. 생성 중 차단은 후보는 있으나
    파트가 비고 `finishReason`이 사유를 든다. 둘 다 없거나 닫힌 어휘 꼴이 아니면 빈 문자열이다.
    """
    feedback = body.get("promptFeedback")
    reason = feedback.get("blockReason") if isinstance(feedback, MappingABC) else None
    if not reason:
        candidates = body.get("candidates")
        first = candidates[0] if isinstance(candidates, list) and candidates else None
        reason = first.get("finishReason") if isinstance(first, MappingABC) else None
    text = str(reason or "")
    return text if _PROVIDER_REASON.fullmatch(text) else ""


# 사고(thinking) 토큰 필드 — provider가 세대별로 다른 이름을 쓴다. 하나만 읽으면 모델을 올린
# 날부터 이 축이 조용히 0이 되고, 그때가 정확히 사고 토큰이 커지는 시점이다.
_THINKING_KEYS: tuple[str, ...] = ("thoughtsTokenCount", "thinkingTokenCount")
# 캐시 적중분 — 입력 토큰 중 **저장된 접두에서 재사용된** 몫. 청구가 이 몫만 할인가라, 캐싱이
# 실제로 걸리는지를 이 값 없이는 말할 수 없다(프롬프트 순서를 고쳐도 효과가 지표에 안 보인다).
_CACHED_KEYS: tuple[str, ...] = ("cachedContentTokenCount", "cachedTokenCount")


def _usage(
    body: Mapping[str, Any],
) -> tuple[int | None, int | None, int | None, int | None, int | None]:
    """생성 응답의 토큰 계량 — (프롬프트, 응답, 총계, 사고, 캐시 적중).

    ⚠️ `candidatesTokenCount`에는 **사고 토큰이 안 들어간다**(총계에는 들어간다). 사고 토큰은 응답
    본문에 보이지 않지만 산출 단가로 청구되므로 별 축으로 뽑는다 — 안 뽑으면 총계와 (프롬프트+응답)이
    어긋난 채 관측 비용만 실제보다 작아진다.
    """
    usage = body.get("usageMetadata")
    if not isinstance(usage, dict):
        return None, None, None, None, None
    thinking = next((usage[key] for key in _THINKING_KEYS if usage.get(key) is not None), None)
    cached = next((usage[key] for key in _CACHED_KEYS if usage.get(key) is not None), None)
    return (
        usage.get("promptTokenCount"),
        usage.get("candidatesTokenCount"),
        usage.get("totalTokenCount"),
        thinking,
        cached,
    )


@dataclass
class GeminiClient:
    """산문 단발 + structured output 클라이언트(`LlmClient`·`StructuredExtractionClient`).

    모델은 **호출 인자**다(코드 기본값 금지). `role`은 관측 집계 축이라 호출자가 넘기지 않는
    경우 모델 문자열만으로 집계된다.
    """

    transport: HttpLlmTransport
    observer: LlmObserver | None = None
    # 모델 → 용도(role) 역인덱스. 잡 설정의 배정 스냅샷을 그대로 넘겨받아 관측 집계에 쓴다.
    role_by_model: Mapping[str, str] = field(default_factory=dict)
    # 용도 → 사고 강도 조회(잡 설정 주입). 미주입이면 아무것도 싣지 않는다 — provider 기본값으로
    # 돈다는 뜻이고, 그게 이 축이 생기기 전의 거동이다(테스트·단발 스크립트 경로 보존).
    thinking_for: Callable[[str], int | str] | None = None

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        """system+user 1쌍 무상태 호출(LLM 호출은 무상태 단발). 빈 산출은 실패로 승격한다(조용한 성공 0)."""
        return self._generate(model=model, system=system, user=user, schema=None, purpose=purpose)

    def complete_structured(
        self, *, model: str, system: str, user: str, schema: Mapping[str, Any], purpose: str = ""
    ) -> str:
        """`responseSchema` 강제 호출 — JSON 문자열 반환(파싱은 호출자 몫)."""
        return self._generate(model=model, system=system, user=user, schema=schema, purpose=purpose)

    def _generate(
        self,
        *,
        model: str,
        system: str,
        user: str,
        schema: Mapping[str, Any] | None,
        purpose: str = "",
    ) -> str:
        body: dict[str, Any] = {
            "systemInstruction": {"parts": [{"text": system}]},
            # role은 필수다(프로브 실증 — 생략 시 400).
            "contents": [{"role": "user", "parts": [{"text": user}]}],
        }
        if schema is not None:
            body["generationConfig"] = {
                "responseMimeType": "application/json",
                "responseSchema": _to_response_schema(schema),
            }
        if self.thinking_for is not None:
            # 사고 강도는 **용도별**이다 — 같은 모델이 채점도 하고 번역도 하는데 필요한 사고량이
            # 다르다. 응답 본문에 안 보이면서 산출 단가로 청구되는 축이라 명시한다.
            config = body.setdefault("generationConfig", {})
            config["thinkingConfig"] = _thinking_config(self.thinking_for(purpose))
        started = time.monotonic()
        attempts = 1
        try:
            payload, attempts = self.transport.post(model, METHOD_GENERATE, body, purpose=purpose)
        except Exception as exc:
            self._observe(
                model,
                system,
                user,
                started,
                ok=False,
                # 실패는 시도 횟수를 반환값으로 못 받는다 — 예외가 들고 온 값이 있으면 그것이
                # 실제로 태운 횟수다(없으면 1). 종전에는 세 번 태우고 죽은 호출도 1로 남았다.
                attempts=getattr(exc, "attempts", attempts),
                error=type(exc).__name__,
                purpose=purpose,
                http_status=getattr(exc, "status", None),
                provider_code=getattr(exc, "provider_code", ""),
                provider_message=getattr(exc, "provider_message", ""),
            )
            raise
        text = _text_from(payload)
        prompt_tokens, completion_tokens, total_tokens, thinking_tokens, cached_tokens = _usage(
            payload
        )
        ok = bool(text.strip())
        # 빈 산출이면 provider가 적어 보낸 차단·종료 사유를 함께 남긴다 — 없으면 「왜 비었는지」가
        # 관측에도 격리 사유에도 안 남아, 안전 설정으로 풀리는 차단인지 설정으로 못 푸는 차단인지를
        # 가를 수 없다(체인소 맨 8화 전투 기록: 200 응답에 빈 후보가 1초 안에 두 번 왔다).
        block_reason = "" if ok else _empty_reason(payload)
        self._observe(
            model,
            system,
            user,
            started,
            ok=ok,
            attempts=attempts,
            response_text=text,
            prompt_tokens=prompt_tokens,
            completion_tokens=completion_tokens,
            total_tokens=total_tokens,
            thinking_tokens=thinking_tokens,
            cached_tokens=cached_tokens,
            purpose=purpose,
            http_status=200,  # 여기까지 왔으면 응답은 왔다 — ok=False면 빈 산출이라는 뜻이다.
            provider_code=block_reason,
        )
        if not ok:
            # 빈 산출을 성공으로 넘기면 상류가 그것을 정상 결과로 캐시·게시한다.
            raise LlmCallFailed(
                model, 200, attempts, reason="empty_candidate", provider_code=block_reason
            )
        return text

    def _observe(
        self,
        model: str,
        system: str,
        user: str,
        started: float,
        *,
        ok: bool,
        attempts: int,
        response_text: str = "",
        prompt_tokens: int | None = None,
        completion_tokens: int | None = None,
        total_tokens: int | None = None,
        thinking_tokens: int | None = None,
        cached_tokens: int | None = None,
        error: str = "",
        purpose: str = "",
        http_status: int | None = None,
        provider_code: str = "",
        provider_message: str = "",
    ) -> None:
        if self.observer is None:
            return
        # 본문 차등 탑재·구간 마스킹은 레코드 생산이 강제한다 — 자막 계열 purpose는 여기서 이미
        # 비워지고, 표시된 원문 블록은 사본에서만 가려진다(발신 인자는 위 요청 본문 그대로다).
        self.observer.record(
            build_call_record(
                model=model,
                role=self.role_by_model.get(model, model),
                purpose=purpose,
                latency_ms=int((time.monotonic() - started) * 1000),
                ok=ok,
                system=system,
                user=user,
                response_text=response_text,
                prompt_tokens=prompt_tokens,
                completion_tokens=completion_tokens,
                total_tokens=total_tokens,
                thinking_tokens=thinking_tokens,
                cached_tokens=cached_tokens,
                attempts=attempts,
                error=error,
                http_status=http_status,
                provider_code=provider_code,
                provider_message=provider_message,
            )
        )


def _thinking_config(value: int | str) -> dict[str, Any]:
    """사고 강도 → provider 파라미터. **정수와 등급은 다른 키로 나간다**.

    경량 티어는 토큰 상한(`thinkingBudget` — 0이면 사고를 완전히 끈다)을 받고, 상위 추론 티어는
    등급(`thinkingLevel`)을 받는다. 둘을 한 키로 접으면 어느 한쪽 모델에서 값이 조용히 무시된다 —
    그러면 예산을 정했는데 사고가 그대로 도는 상태가 지표에서만 드러난다.
    """
    return {"thinkingLevel": value} if isinstance(value, str) else {"thinkingBudget": value}


def _to_response_schema(schema: Mapping[str, Any]) -> dict[str, Any]:
    """JSON Schema → Gemini `responseSchema` — provider 방언으로 좁힌다(실측 400 2종 대응).

    controlled generation은 OpenAPI 부분집합만 받는다. 우리 스키마 자산은 JSON Schema 형태라 이
    좁히기가 경계에서 필요하다 — **타입·필드 구조는 그대로 넘긴다**(강제의 의미가 바뀌면 안 된다):

      ① 모르는 키워드 제거 — `$schema`·`additionalProperties`·`$defs` 등이 섞이면 400이다.
      ② **모든 노드에 `type` 필수** — JSON Schema에서는 `{"enum": [...]}`만으로 값 집합을 닫을 수
         있지만 Gemini는 "response schemas didn't specify the schema type field" 400을 낸다
         (2026-07-29 실측). enum만 있는 노드에 `type`을 보충한다. 값 종류로 판별하므로 문자열
         enum이 문자열로, 정수 enum이 정수로 간다.
      ③ **properties 없는 object 금지** — 자유 형식 payload(`{"type": "object"}`)는 provider가
         구조를 만들 수 없어 거부한다. 그 자리는 스키마를 비워 강제 대상에서 뺀다(형태 없는 값은
         애초에 강제할 것이 없다 — 검증은 파싱 단계 코드가 이미 한다).
    """
    unsupported = {"$schema", "$id", "$defs", "definitions", "additionalProperties", "examples"}
    cleaned: dict[str, Any] = {}
    for key, value in schema.items():
        if key in unsupported:
            continue
        if isinstance(value, dict):
            cleaned[key] = _to_response_schema(value)
        elif isinstance(value, list) and key != "enum":
            cleaned[key] = [
                _to_response_schema(item) if isinstance(item, dict) else item for item in value
            ]
        else:
            cleaned[key] = value
    if "enum" in cleaned and "type" not in cleaned:
        cleaned["type"] = _enum_type(cleaned["enum"])
    if cleaned.get("type") == "object" and not cleaned.get("properties"):
        # 형태를 못 세우는 자유 object — 강제하지 않고 통과시킨다(빈 스키마 = 임의 JSON).
        return {}
    return cleaned


def _enum_type(values: Any) -> str:
    """enum 값 종류로 `type` 추론 — 정수 enum을 문자열로 강제하면 파싱이 어긋난다."""
    items = list(values) if isinstance(values, (list, tuple)) else []
    if items and all(isinstance(item, bool) for item in items):
        return "boolean"
    if items and all(isinstance(item, int) and not isinstance(item, bool) for item in items):
        return "integer"
    return "string"


@dataclass
class GeminiEmbeddingClient:
    """임베딩 경계(`pipeline.process.ports.EmbeddingClient`) — `:predict` instances 형태.

    길이·차원 계약(`len(반환) == len(texts)` · 각 벡터 `len == dimension`)을 **경계에서 검증**한다.
    provider가 다른 차원을 돌려주면 벡터 인덱스와 어긋나 검색이 조용히 망가지므로 실패로 끊는다.
    """

    transport: HttpLlmTransport
    observer: LlmObserver | None = None
    batch_size: int = EMBED_BATCH_SIZE

    def embed(
        self, texts: Sequence[str], *, model: str, dimension: int
    ) -> list[tuple[float, ...]]:
        vectors: list[tuple[float, ...]] = []
        for start in range(0, len(texts), self.batch_size):
            batch = list(texts[start : start + self.batch_size])
            vectors.extend(self._embed_batch(batch, model=model, dimension=dimension))
        if len(vectors) != len(texts):
            msg = f"임베딩 길이 계약 위반: 요청 {len(texts)}건 · 응답 {len(vectors)}건"
            raise LlmCallFailed(model, 200, 1, reason=msg)
        return vectors

    def _embed_batch(
        self, batch: Sequence[str], *, model: str, dimension: int
    ) -> list[tuple[float, ...]]:
        body = {
            "instances": [{"content": text} for text in batch],
            "parameters": {"outputDimensionality": dimension},
        }
        started = time.monotonic()
        attempts = 1
        try:
            payload, attempts = self.transport.post(
                model, METHOD_PREDICT, body, purpose=EMBED_PURPOSE
            )
        except Exception as exc:
            self._observe(
                model,
                batch,
                started,
                ok=False,
                attempts=getattr(exc, "attempts", attempts),
                error=type(exc).__name__,
                http_status=getattr(exc, "status", None),
                provider_code=getattr(exc, "provider_code", ""),
                provider_message=getattr(exc, "provider_message", ""),
            )
            raise
        tokens = _embedding_tokens(payload)
        vectors = [_embedding_values(item) for item in payload.get("predictions") or []]
        for vector in vectors:
            if len(vector) != dimension:
                self._observe(
                    model,
                    batch,
                    started,
                    ok=False,
                    attempts=attempts,
                    error="dimension",
                    tokens=tokens,
                    http_status=200,
                )
                msg = f"임베딩 차원 계약 위반: 기대 {dimension} · 실제 {len(vector)}"
                raise LlmCallFailed(model, 200, attempts, reason=msg)
        self._observe(model, batch, started, ok=True, attempts=attempts, tokens=tokens, http_status=200)
        return vectors

    def _observe(
        self,
        model: str,
        batch: Sequence[str],
        started: float,
        *,
        ok: bool,
        attempts: int,
        error: str = "",
        tokens: int | None = None,
        http_status: int | None = None,
        provider_code: str = "",
        provider_message: str = "",
    ) -> None:
        """임베딩 콜 1건 관측 — 토큰 계량 포함(비용 축이 0으로 잡히던 자리).

        레코드를 콜 경계와 같은 생산 함수로 만든다: 본문은 미등재 purpose라 어차피 안 실리고
        (fail-closed), 유닛·라운드 좌표가 함께 스탬프돼 임베딩 콜이 그 유닛 컨테이너 안에서 읽힌다.
        토큰은 응답 계량(instance별 token_count 합)이라 실패·차원 위반 경로에서도 받은 만큼 싣는다.
        """
        if self.observer is None:
            return
        joined = "\n".join(batch)
        self.observer.record(
            build_call_record(
                model=model,
                role=ROLE_EMBEDDING,
                purpose=EMBED_PURPOSE,
                latency_ms=int((time.monotonic() - started) * 1000),
                ok=ok,
                system="",
                user=joined,
                prompt_tokens=tokens,
                total_tokens=tokens,
                attempts=attempts,
                error=error,
                http_status=http_status,
                provider_code=provider_code,
                provider_message=provider_message,
            )
        )


def _embedding_tokens(body: Mapping[str, Any]) -> int | None:
    """임베딩 응답의 토큰 계량 — instance별 `embeddings.statistics.token_count` 합.

    임베딩은 `usageMetadata`가 아니라 예측 항목마다 통계를 달고 온다. 이 축을 안 실으면 관측 집계에서
    임베딩 모델이 **0토큰·0원**으로 잡힌다 — 실제로는 코퍼스 전량이 지나가는 최대 물량 경로다.
    계량이 아예 없는 응답 형태면 None(0으로 적어 "쟀는데 0"으로 위장하지 않는다).
    """
    total = 0
    counted = False
    for prediction in body.get("predictions") or []:
        if not isinstance(prediction, MappingABC):
            continue
        embeddings = prediction.get("embeddings")
        stats = embeddings.get("statistics") if isinstance(embeddings, MappingABC) else None
        count = stats.get("token_count") if isinstance(stats, MappingABC) else None
        if isinstance(count, (int, float)) and not isinstance(count, bool):
            total += int(count)
            counted = True
    return total if counted else None


def _embedding_values(prediction: Mapping[str, Any]) -> tuple[float, ...]:
    """`predictions[i].embeddings.values`(Vertex 형태) — 평면 `values`도 받는다."""
    embeddings = prediction.get("embeddings")
    if isinstance(embeddings, MappingABC):
        return tuple(float(v) for v in embeddings.get("values") or ())
    return tuple(float(v) for v in prediction.get("values") or ())


def load_schema(raw: str) -> dict[str, Any]:
    """JSON 스키마 문자열 파싱 헬퍼(스키마 자산 파일 → responseSchema 경로)."""
    return json.loads(raw)
