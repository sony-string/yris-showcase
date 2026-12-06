"""실 OpenAI 클라이언트 — Responses API REST 직접 호출.

**요청 형태는 실증 고정값**(프로브): 엔드포인트는 `POST /v1/responses`이고 모델은 **본문에**
들어간다(Vertex는 경로에 들어간다). 구조화 출력은 `text.format = {type: json_schema, name,
schema, strict: true}`이며, 사고 강도는 `reasoning.effort`다. 응답 텍스트는 최상단이 아니라
`output[]`의 `message` 항목 안 `content[].text`에 있다 — 그 배열에는 `reasoning` 항목도 함께
오므로 종류로 골라야 한다.

**`store: false`를 항상 싣는다.** 기본값은 provider가 응답을 보관하는 쪽인데, 이 파이프라인의
프롬프트에는 자막 원문이 실린다(C-2 원문 비저장). 우리 관측에서 본문을 가려 놓고 provider
계정에는 남겨 두면 그 규율이 반만 지켜진 것이다.

**사고 강도는 등급 문자열만 받는다.** Gemini 2.5 세대가 쓰는 토큰 상한(정수)은 이 provider에
없는 축이라, 정수가 오면 **조용히 무시하지 않고 거부**한다 — 값이 먹지 않은 채로 도는 것이
정확히 오늘 사고의 형태였다(등급을 정수 자리에 보내 400, 정수를 등급 자리에 보내 무시).

전송·예산·재시도·시도 관측은 provider 공용(`llm.transport`)이다. 이 모듈이 소유하는 것은 요청
형태와 응답 해석뿐이다.
"""

from __future__ import annotations

import json
import time
from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from llm.observation import ROLE_EMBEDDING, build_call_record
from llm.openai_schema import drop_forced_nulls, to_strict_schema, unwrap_root
from llm.transport import HttpLlmTransport, LlmCallFailed, drop_nul

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from llm.observation import LlmObserver

BASE_URL = "https://api.openai.com"
API_VERSION = "v1"
# 이 provider의 호출 종류는 하나다(응답 생성). 관측 시도 레코드의 `method` 축에도 이 값이 실린다.
METHOD_RESPONSES = "responses"
# 임베딩 호출 경로. 응답 생성과 요청·응답 형태가 전혀 달라 클라이언트를 따로 둔다.
METHOD_EMBEDDINGS = "embeddings"
# 한 요청에 싣는 텍스트 수 — 구글 경로와 같은 값으로 맞춘다(관측·재시도 계량 비교 가능하게).
EMBED_BATCH_SIZE = 32
# 관측 용도 문자열은 **구글 경로와 같은 값**을 쓴다 — provider를 바꿨다고 집계 축이 갈리면
# 전환 전후 비용·지연 비교가 끊긴다(모델 이름이 이미 provider를 말한다).
EMBED_PURPOSE = "embedding:predict"

# 강제 스키마의 이름 — provider가 요구하는 식별자이고 오류 메시지에 그대로 실린다.
SCHEMA_NAME = "yris_structured_output"

# 사고 강도 등급. provider가 받는 어휘이며, 정수(토큰 상한)는 이 축에 없다.
REASONING_EFFORTS: frozenset[str] = frozenset({"none", "low", "medium", "high", "xhigh", "max"})


class UnsupportedThinkingValue(RuntimeError):
    """이 provider가 받을 수 없는 사고 강도 — **조용히 무시하지 않는다**.

    무시하면 예산을 정했는데 사고가 provider 기본값으로 도는 상태가 되고, 그 사실은 청구서에서만
    드러난다. 값이 어디서 왔는지(용도)를 함께 적어 설정의 어느 줄을 고칠지 바로 보이게 한다.
    """

    def __init__(self, purpose: str, value: object) -> None:
        where = f"용도 {purpose!r}" if purpose else "기본값"
        super().__init__(
            f"OpenAI 사고 강도 무효({where}): {value!r} — "
            f"이 provider는 등급 문자열만 받는다({sorted(REASONING_EFFORTS)}). "
            "토큰 상한(정수)은 Gemini 2.5 세대의 축이다."
        )


@dataclass(frozen=True)
class OpenAiEndpoint:
    """호출 대상 좌표. 모델은 경로에 없다(본문에 실린다) — `url`이 model을 쓰지 않는 이유다."""

    api_key: str
    base_url: str = BASE_URL
    # 조직·프로젝트 헤더(선택). 키가 프로젝트에 묶여 있으면 불필요하다.
    organization: str = ""
    project: str = ""

    def url(self, model: str, method: str) -> str:
        # 모델은 본문에 실린다 — 좌표 계약을 맞추느라 인자로 받되 쓰지 않는다.
        del model
        return f"{self.base_url}/{API_VERSION}/{method}"

    def headers(self) -> dict[str, str]:
        headers = {"Authorization": f"Bearer {self.api_key}", "Content-Type": "application/json"}
        if self.organization:
            headers["OpenAI-Organization"] = self.organization
        if self.project:
            headers["OpenAI-Project"] = self.project
        return headers


@dataclass
class OpenAiClient:
    """산문 단발 + structured output 클라이언트(`LlmClient`·`StructuredExtractionClient`).

    Gemini 클라이언트와 **같은 경계**를 구현한다 — 호출부는 어느 provider인지 모른다(모델 이름만
    넘긴다). 갈리는 것은 이 안쪽의 요청 형태뿐이다.
    """

    transport: HttpLlmTransport
    observer: LlmObserver | None = None
    # 모델 → 용도(role) 역인덱스. 잡 설정의 배정 스냅샷을 그대로 넘겨받아 관측 집계에 쓴다.
    role_by_model: Mapping[str, str] = field(default_factory=dict)
    # 용도 → 사고 강도 조회(잡 설정 주입). 미주입이면 아무것도 싣지 않는다 — provider 기본값으로
    # 돈다는 뜻이고, 그게 이 축이 생기기 전의 거동이다(테스트·단발 스크립트 경로 보존).
    thinking_for: Callable[[str], int | str] | None = None

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        """system+user 1쌍 무상태 호출. 빈 산출은 실패로 승격한다(조용한 성공 0)."""
        return self._generate(model=model, system=system, user=user, schema=None, purpose=purpose)

    def complete_structured(
        self, *, model: str, system: str, user: str, schema: Mapping[str, Any], purpose: str = ""
    ) -> str:
        """엄격 JSON Schema 강제 호출 — JSON 문자열 반환(파싱은 호출자 몫).

        나가는 스키마는 엄격 방언으로 좁히고, 돌아온 값에서는 **그 좁히기가 강요한 null만** 되돌린다
        (`llm.openai_schema`). 그래서 호출자는 Gemini에서 받던 것과 같은 모양을 본다.
        """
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
            "model": model,
            "input": user,
            # provider 보관 금지 — 프롬프트에 자막 원문이 실리는 파이프라인이다(C-2).
            "store": False,
        }
        if system:
            body["instructions"] = system
        if purpose:
            # 같은 용도의 호출을 같은 캐시 쪽으로 보낸다 — provider 자동 프롬프트 캐시는 앞머리가 같아도
            # 요청이 흩어지면 맞지 않는다(실측: 시스템 프롬프트가 같은 심판 콜의 캐시 입력 약 29%). 산출에는
            # 영향이 없다(gpt-5.6-terra 프로브로 수용 확인).
            body["prompt_cache_key"] = purpose
        if schema is not None:
            body["text"] = {
                "format": {
                    "type": "json_schema",
                    "name": SCHEMA_NAME,
                    "schema": to_strict_schema(schema),
                    "strict": True,
                }
            }
        if self.thinking_for is not None:
            body["reasoning"] = {"effort": _effort(self.thinking_for(purpose), purpose)}
        started = time.monotonic()
        attempts = 1
        try:
            payload, attempts = self.transport.post(model, METHOD_RESPONSES, body, purpose=purpose)
        except Exception as exc:
            self._observe(
                model,
                system,
                user,
                started,
                ok=False,
                # 실패는 시도 횟수를 반환값으로 못 받는다 — 예외가 들고 온 값이 있으면 그것이
                # 실제로 태운 횟수다(없으면 1).
                attempts=getattr(exc, "attempts", attempts),
                error=type(exc).__name__,
                purpose=purpose,
                http_status=getattr(exc, "status", None),
                provider_code=getattr(exc, "provider_code", ""),
                provider_message=getattr(exc, "provider_message", ""),
            )
            raise
        text = _text_from(payload)
        if schema is not None and text.strip():
            text = _restore(text, schema)
        prompt_tokens, completion_tokens, total_tokens, thinking_tokens, cached_tokens = _usage(
            payload
        )
        ok = bool(text.strip())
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
        )
        if not ok:
            # 빈 산출을 성공으로 넘기면 상류가 그것을 정상 결과로 캐시·게시한다. 사고만 하다
            # 상한에 걸린 응답이 이 모양으로 온다(`status: incomplete`).
            raise LlmCallFailed(model, 200, attempts, reason=_incomplete_reason(payload))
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
        # 본문 차등 탑재·구간 마스킹은 레코드 생산이 강제한다(provider와 무관한 규율).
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


def _effort(value: int | str, purpose: str) -> str:
    """사고 강도 → `reasoning.effort`. 등급만 받는다(정수는 이 provider의 축이 아니다)."""
    if isinstance(value, str) and value in REASONING_EFFORTS:
        return value
    raise UnsupportedThinkingValue(purpose, value)


def _text_from(body: Mapping[str, Any]) -> str:
    """응답에서 텍스트만 추출 — `output[]`의 message 항목 안 `output_text`들을 잇는다.

    같은 배열에 `reasoning` 항목이 함께 오므로 **종류로 고른다**. 순서·개수에 기대지 않는 이유는
    사고 항목이 있을 때와 없을 때 인덱스가 달라지기 때문이다.
    """
    parts: list[str] = []
    for item in body.get("output") or ():
        if not isinstance(item, Mapping) or item.get("type") != "message":
            continue
        for chunk in item.get("content") or ():
            if isinstance(chunk, Mapping) and chunk.get("type") == "output_text":
                parts.append(str(chunk.get("text", "")))
    # NUL은 어떤 산출에도 내용이 아니고 PostgreSQL이 싣지 못한다 — 경계에서 뗀다(JSON 이스케이프 포함).
    return drop_nul("".join(parts))


def _restore(text: str, schema: Mapping[str, Any]) -> str:
    """엄격 강요분을 되돌린다(감싼 루트 벗기기 + 강요된 null 제거).

    파싱 불가면 원문 그대로 — 판정은 호출자 몫이고, 여기서 실패로 접으면 파싱 실패 정책(K회
    재호출)이 두 군데로 갈린다.
    """
    try:
        parsed = json.loads(text)
    except (json.JSONDecodeError, TypeError):
        return text
    restored = drop_forced_nulls(unwrap_root(parsed, schema), schema)
    return json.dumps(restored, ensure_ascii=False)


def _incomplete_reason(body: Mapping[str, Any]) -> str:
    """빈 산출의 provider 측 사유(닫힌 어휘) — 없으면 `empty_candidate`.

    사고만 하다 상한에 걸린 경우 `incomplete_details.reason`에 그 사실이 적혀 온다. 이 값이
    없으면 「사고 상한을 올려라」와 「모델이 할 말이 없었다」를 구별할 수 없다.
    """
    details = body.get("incomplete_details")
    if isinstance(details, Mapping):
        reason = details.get("reason")
        if isinstance(reason, str) and reason:
            return reason
    return "empty_candidate"


def _usage(
    body: Mapping[str, Any],
) -> tuple[int | None, int | None, int | None, int | None, int | None]:
    """응답의 토큰 계량 — (프롬프트, 응답, 총계, 사고, 캐시 적중).

    ⚠️ `output_tokens`에는 **사고 토큰이 이미 들어 있다**(Gemini는 빼고 준다). 그대로 응답 축에
    실으면 집계가 사고를 두 번 세므로(`tokens_by_model`이 응답 + 사고를 더한다) 여기서 빼서
    넘긴다 — 두 provider의 레코드가 같은 뜻을 갖게 하는 자리다.
    """
    usage = body.get("usage")
    if not isinstance(usage, Mapping):
        return None, None, None, None, None
    thinking = _nested_int(usage, "output_tokens_details", "reasoning_tokens")
    cached = _nested_int(usage, "input_tokens_details", "cached_tokens")
    output = usage.get("output_tokens")
    completion = output - (thinking or 0) if isinstance(output, int) else None
    return (
        usage.get("input_tokens"),
        completion,
        usage.get("total_tokens"),
        thinking,
        cached,
    )


def _nested_int(usage: Mapping[str, Any], outer: str, inner: str) -> int | None:
    body = usage.get(outer)
    if not isinstance(body, Mapping):
        return None
    value = body.get(inner)
    return value if isinstance(value, int) and not isinstance(value, bool) else None


@dataclass
class OpenAiEmbeddingClient:
    """임베딩 경계(`pipeline.process.ports.EmbeddingClient`) — OpenAI `/v1/embeddings` 형태.

    구글 경로와 **같은 경계·같은 계약**이다(길이·차원을 경계에서 검증한다). provider가 다른 차원을
    돌려주면 벡터 인덱스와 어긋나 선별이 조용히 망가지므로 실패로 끊는다 — 관련도 계산이 길이가
    다른 벡터를 유사도 0으로 삼키기 때문에, 여기서 안 끊으면 오류 없이 품질만 무너진다.

    요청 형태만 갈린다: 구글은 경로에 모델을 싣고 `instances` 배열에 `parameters.outputDimensionality`를
    붙이는데, 이쪽은 본문에 `model`·`input`·`dimensions`를 싣는다.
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
        body = {"model": model, "input": list(batch), "dimensions": dimension}
        started = time.monotonic()
        attempts = 1
        try:
            payload, attempts = self.transport.post(
                model, METHOD_EMBEDDINGS, body, purpose=EMBED_PURPOSE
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
        vectors = [_embedding_values(item) for item in _ordered_data(payload)]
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
        self._observe(
            model, batch, started, ok=True, attempts=attempts, tokens=tokens, http_status=200
        )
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
        """임베딩 콜 1건 관측 — 구글 경로와 같은 축(용도·역할·토큰)."""
        if self.observer is None:
            return
        self.observer.record(
            build_call_record(
                model=model,
                role=ROLE_EMBEDDING,
                purpose=EMBED_PURPOSE,
                latency_ms=int((time.monotonic() - started) * 1000),
                ok=ok,
                system="",
                user="\n".join(batch),
                prompt_tokens=tokens,
                total_tokens=tokens,
                attempts=attempts,
                error=error,
                http_status=http_status,
                provider_code=provider_code,
                provider_message=provider_message,
            )
        )


def _ordered_data(body: Mapping[str, Any]) -> list[Mapping[str, Any]]:
    """`data` 항목을 **`index` 순으로** 돌려준다 — 응답 순서를 믿지 않는다.

    이 경계의 계약이 「요청 i번째 텍스트의 벡터가 반환 i번째」인데, 문서가 순서를 보장하더라도
    그것을 여기서 다시 세우는 비용이 정렬 한 번이다. 어긋나면 전 코퍼스의 벡터가 한 칸씩 밀린 채
    오류 없이 저장되고, 그 사고는 검색 품질로만 드러나 사후에 못 잡는다.
    """
    items = [item for item in body.get("data") or () if isinstance(item, Mapping)]
    return sorted(items, key=lambda item: item.get("index", 0))


def _embedding_tokens(body: Mapping[str, Any]) -> int | None:
    """임베딩 응답의 토큰 계량 — `usage.prompt_tokens`(없으면 `total_tokens`).

    안 실으면 관측 집계에서 임베딩 모델이 0토큰·0원으로 잡힌다 — 실제로는 코퍼스 전량이 지나가는
    경로다. 계량이 아예 없는 응답 형태면 None(0으로 적어 「쟀는데 0」으로 위장하지 않는다).
    """
    usage = body.get("usage")
    if not isinstance(usage, Mapping):
        return None
    for key in ("prompt_tokens", "total_tokens"):
        value = usage.get(key)
        if isinstance(value, int) and not isinstance(value, bool):
            return value
    return None


def _embedding_values(item: Mapping[str, Any]) -> tuple[float, ...]:
    """`data[i].embedding` — 평면 실수 배열."""
    return tuple(float(v) for v in item.get("embedding") or ())
