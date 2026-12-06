"""provider 오류 봉투 읽기 — 코드·설명을 갈라 건진다(전송 계층 공통).

실패한 호출에서 provider가 이유를 적어 보내는데 상태 코드만 남기면 400이 왜 400인지가 기록에
없다. 봉투 형태는 provider마다 다르고, 낯선 방식으로 실패하는 쪽일수록 이 축이 필요하다.
"""

from __future__ import annotations

from llm.provider_errors import read_provider_error


def test_a_google_error_envelope_yields_its_status_and_message() -> None:
    """모델을 바꾼 날 400의 원인이 응답에 그대로 적혀 왔다 — 그것이 건져지는 형태다."""
    payload = {
        "error": {
            "code": 400,
            "message": "thinking_level is not supported by this model",
            "status": "INVALID_ARGUMENT",
        }
    }
    assert read_provider_error(payload) == (
        "INVALID_ARGUMENT",
        "thinking_level is not supported by this model",
    )


def test_an_openai_error_envelope_yields_its_more_specific_code() -> None:
    """`code`가 `type`보다 구체적이다 — 어느 파라미터가 문제인지가 코드 축에서 갈린다."""
    payload = {
        "error": {
            "message": "Unsupported parameter: 'max_tokens'",
            "type": "invalid_request_error",
            "code": "unsupported_parameter",
        }
    }
    assert read_provider_error(payload) == (
        "unsupported_parameter",
        "Unsupported parameter: 'max_tokens'",
    )


def test_a_numeric_code_never_becomes_the_code_axis() -> None:
    """Google의 `code`는 정수(400)다 — 상태 코드는 이미 있는 축이라 여기서 중복되면 안 된다."""
    code, _ = read_provider_error({"error": {"code": 400, "message": "bad"}})
    assert code == ""


def test_a_list_wrapped_envelope_is_unwrapped() -> None:
    """Vertex는 같은 봉투를 리스트 한 겹에 싸 보내기도 한다."""
    payload = [{"error": {"status": "RESOURCE_EXHAUSTED", "message": "Quota exceeded"}}]
    assert read_provider_error(payload) == ("RESOURCE_EXHAUSTED", "Quota exceeded")


def test_a_flat_error_body_without_the_envelope_is_still_read() -> None:
    payload = {"status": "UNAVAILABLE", "message": "backend overloaded"}
    assert read_provider_error(payload) == ("UNAVAILABLE", "backend overloaded")


def test_an_unknown_shape_yields_nothing_instead_of_guessing() -> None:
    """진단이 없는 것과 지어낸 진단은 다르다 — 뒤쪽은 원인 추적을 엉뚱한 데로 보낸다."""
    assert read_provider_error({"candidates": []}) == ("", "")
    assert read_provider_error([]) == ("", "")
    assert read_provider_error("<html>502 Bad Gateway</html>") == ("", "")
    assert read_provider_error(None) == ("", "")


def test_a_multiline_message_is_handed_over_whole() -> None:
    """읽기 좋게 접는 것은 뒷단(관측 레코드 생산)의 몫이다 — 여기서 접으면 표시된 원문 구간을
    정확 일치로 가리는 대조가 헛돈다(가려야 할 구간이 그대로 남는다)."""
    payload = {"error": {"message": 'Invalid JSON payload received.\n  Unknown name "foo"\n'}}
    _, message = read_provider_error(payload)
    assert message == 'Invalid JSON payload received.\n  Unknown name "foo"'
