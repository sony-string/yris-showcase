"""S3 이미지 스토어 — 콘텐츠 해시 키·멱등·적재 실패 승격·content-type(실 S3 0, 페이크 클라이언트).

최종 키에는 바이트 sha256 앞 16자가 들어간다(추측 불가 세그먼트 — 비서명 공개 CDN 전제).
레코드에는 S3 키만 남으므로 **적재 실패를 조용히 넘기면 키는 있는데 객체가 없는 상태**가
된다(FE가 깨진 이미지를 렌더). 그래서 실패는 예외다 — 어댑터 계약 ⓒ와 같은 방향.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass, field
from typing import Any

import pytest
from adapters.http import HttpSession, RateLimiter
from pipeline.collect.image_store_s3 import ImageStoreError, S3ImageStore


@dataclass
class _HttpResponse:
    status_code: int
    content: bytes = b""

    def json(self) -> dict[str, Any]:
        return {}


@dataclass
class _FakeHttp:
    status: int = 200
    content: bytes = b"bytes"
    requests: list[str] = field(default_factory=list)

    def request(self, method, url, **kwargs):
        self.requests.append(url)
        return _HttpResponse(self.status, self.content)

    def close(self) -> None:
        return None


@dataclass
class _FakeS3:
    existing: set[str] = field(default_factory=set)
    puts: list[dict[str, Any]] = field(default_factory=list)
    put_fails: bool = False

    def head_object(self, *, Bucket, Key):
        if Key not in self.existing:
            msg = "404"
            raise RuntimeError(msg)
        return {}

    def put_object(self, *, Bucket, Key, Body, ContentType):
        if self.put_fails:
            msg = "denied"
            raise RuntimeError(msg)
        self.puts.append({"bucket": Bucket, "key": Key, "body": Body, "type": ContentType})


def _store(http: _FakeHttp, s3: _FakeS3, **kw) -> S3ImageStore:
    session = HttpSession(rate_limiter=RateLimiter(), sleeper=lambda _s: None, _client=http)
    return S3ImageStore(bucket="yris-images", session=session, client=s3, **kw)


def test_bytes_are_uploaded_under_content_hash_key() -> None:
    """최종 키 = 몸통 + 바이트 sha256 앞 16자 + .img — put이 완성된 키를 반환한다."""
    s3 = _FakeS3()
    key = _store(_FakeHttp(), s3).put("character/42/tanjiro", "https://img.test/a.jpg")
    digest = hashlib.sha256(b"bytes").hexdigest()[:16]
    assert key == f"character/42/tanjiro.{digest}.img"
    assert s3.puts[0]["key"] == key
    assert s3.puts[0]["type"] == "image/jpeg"
    assert s3.puts[0]["body"] == b"bytes"


def test_prefix_is_applied_to_the_object_key_but_not_returned() -> None:
    """prefix는 버킷 내 네임스페이스 — 오브젝트 키에만 붙고 레코드용 반환 키에는 없다."""
    s3 = _FakeS3()
    key = _store(_FakeHttp(), s3, prefix="staging/").put("character/1/a", "https://img.test/a.png")
    assert s3.puts[0]["key"] == f"staging/{key}"
    assert not key.startswith("staging/")


def test_unchanged_content_is_not_reuploaded() -> None:
    """같은 바이트 = 같은 키. 존재 확인이 해시 뒤라 다운로드는 매번 하되 재업로드는 없다."""
    http = _FakeHttp()
    s3 = _FakeS3()
    store = _store(http, s3)
    key = store.put("character/42/tanjiro", "https://img.test/a.jpg")
    s3.existing.add(key)
    again = store.put("character/42/tanjiro", "https://img.test/a.jpg")
    assert again == key
    assert store.skipped == 1
    assert len(s3.puts) == 1  # 두 번째 put은 업로드 없음
    assert len(http.requests) == 2  # 해시가 바이트에서 나오므로 다운로드는 매번


def test_changed_content_gets_a_new_key() -> None:
    """원천이 이미지를 교체하면 키가 갈라진다(콘텐츠 주소) — 옛 키를 덮어쓰지 않는다."""
    s3 = _FakeS3()
    http = _FakeHttp(content=b"v1")
    store = _store(http, s3)
    first = store.put("character/1/a", "https://img.test/a.png")
    http.content = b"v2"
    second = store.put("character/1/a", "https://img.test/a.png")
    assert first != second
    assert [p["key"] for p in s3.puts] == [first, second]


def test_source_fetch_failure_is_promoted() -> None:
    """조용히 넘기면 레코드에는 키가 남는데 객체가 없다."""
    with pytest.raises(ImageStoreError):
        _store(_FakeHttp(status=404), _FakeS3()).put("k", "https://img.test/a.jpg")


def test_upload_failure_is_promoted() -> None:
    with pytest.raises(ImageStoreError):
        _store(_FakeHttp(), _FakeS3(put_fails=True)).put("k", "https://img.test/a.jpg")


def test_unknown_extension_falls_back_to_octet_stream() -> None:
    """잘못된 타입을 지어내지 않는다(미상은 미상으로)."""
    s3 = _FakeS3()
    _store(_FakeHttp(), s3).put("k", "https://img.test/asset")
    assert s3.puts[0]["type"] == "application/octet-stream"
