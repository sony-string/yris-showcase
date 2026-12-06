"""S3 이미지 스토어 — `pipeline.collect.assets.ImageStore` 프로덕션 구현.

레코드에 남는 것은 **S3 키뿐**이고 바이트는 DB에 들어가지 않는다. 이 구현은 원천 URL에서
바이트를 받아 버킷에 올리는 일만 한다 — 게이트(토글·정체 노출형 의심·reveal)는 호출측(`assets.py`)이
이미 판정했고, 여기까지 온 것은 적재해도 되는 자산이다.

boto3는 optional extra `s3`다(`pg`·`dynamodb` 관례 동형) — 지연 import.

**키는 콘텐츠 주소다**: 최종 키 = 몸통(작품·엔티티) + 바이트 sha256 앞 16자(`image_object_key`).
해시 세그먼트는 비서명 공개 CDN 전제의 추측 불가 요건을 진다 — 키를 조립하려면 바이트가
필요하므로, 게시 전 이미지에 키를 지어내 도달하는 경로가 없다.

**멱등**: 같은 바이트는 같은 키다 — 존재 확인이 해시 산출 **뒤**라 재수집도 원천 다운로드는
매번 하지만(해시가 바이트에서 나온다), 업로드는 내용이 실제로 바뀐 경우에만 일어난다. 원천이
이미지를 교체하면 새 키로 갈라지고 옛 객체는 남는다(삭제는 별도 명령 축 — 여기서 지우지 않는다).

**실패는 예외**다: 적재 실패를 조용히 넘기면 레코드에는 S3 키가 남는데 객체가 없다 — FE가 깨진
이미지를 렌더한다. 어댑터 계약 ⓒ와 같은 방향이다(빈 성공 금지).
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from pipeline.collect.assets import image_object_key

if TYPE_CHECKING:
    from adapters.http import HttpSession


class ImageStoreError(RuntimeError):
    """이미지 적재 실패 — 레코드의 S3 키가 실제 객체와 어긋나는 상태를 만들지 않는다."""


@dataclass
class S3ImageStore:
    """`ImageStore` 구현 — 원천 URL → 버킷 객체. 몸통은 호출측이, 해시 세그먼트는 여기가 정한다."""

    bucket: str
    session: HttpSession
    prefix: str = ""
    client: Any = field(default=None, repr=False)
    # 진단 축(스모크 실측) — 실제 적재·스킵 건수.
    uploaded: int = 0
    skipped: int = 0

    def put(self, key_stem: str, source_url: str) -> str:
        status, body = self._download(source_url)
        if status != 200 or not body:
            msg = f"이미지 원천 조회 실패: status={status} key_stem={key_stem}"
            raise ImageStoreError(msg)
        key = image_object_key(key_stem, hashlib.sha256(body).hexdigest()[:16])
        object_key = f"{self.prefix}{key}"
        if self._exists(object_key):  # 같은 바이트 = 같은 키 — 내용 불변이면 재업로드 없음
            self.skipped += 1
            return key
        try:
            self._s3().put_object(
                Bucket=self.bucket,
                Key=object_key,
                Body=body,
                ContentType=_content_type(source_url),
            )
        except Exception as exc:
            msg = f"이미지 S3 적재 실패: key={key}"
            raise ImageStoreError(msg) from exc
        self.uploaded += 1
        return key

    def _download(self, source_url: str) -> tuple[int, bytes]:
        """원천 바이트 — 세션의 타임아웃·식별자 규율을 그대로 탄다."""
        return self.session.get_bytes(source_url)

    def _exists(self, object_key: str) -> bool:
        try:
            self._s3().head_object(Bucket=self.bucket, Key=object_key)
        except Exception:
            return False
        return True

    def _s3(self) -> Any:
        if self.client is None:
            import boto3  # 지연 import — optional extra `s3`.

            self.client = boto3.client("s3")
        return self.client


def _content_type(source_url: str) -> str:
    """확장자 기반 content-type(결정적). 미상은 옥텟 스트림 — 잘못된 타입을 지어내지 않는다."""
    lowered = source_url.lower().split("?", 1)[0]
    for suffix, media_type in (
        (".jpg", "image/jpeg"),
        (".jpeg", "image/jpeg"),
        (".png", "image/png"),
        (".webp", "image/webp"),
        (".gif", "image/gif"),
    ):
        if lowered.endswith(suffix):
            return media_type
    return "application/octet-stream"
