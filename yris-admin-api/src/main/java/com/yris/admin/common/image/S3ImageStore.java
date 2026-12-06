package com.yris.admin.common.image;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * S3에 넣는 구현.
 *
 * <p>얇게 둔다 — 이 클래스가 지는 것은 «넣고 최종 키를 돌려준다» 하나다. 키 규칙은 {@link ContentAddressedKey}가, 무엇을 넣을지는 호출자가
 * 정한다.
 *
 * <p><strong>존재 확인을 먼저 하지 않는다.</strong> 같은 바이트면 키가 같아 같은 자리를 덮으므로 결과가 같고, 확인 왕복만 는다. S3의 {@code
 * PutObject}는 덮어쓰기가 기본 동작이다.
 *
 * <p>자격증명은 기본 체인이 푼다 — 배포에서는 태스크 역할이고, 그 역할에 {@code s3:PutObject}를 붙이는 것은 인프라 몫이다.
 */
public class S3ImageStore implements ImageStore {

  private final S3Client s3Client;
  private final String bucket;

  public S3ImageStore(S3Client s3Client, String bucket) {
    this.s3Client = s3Client;
    this.bucket = bucket;
  }

  @Override
  public String put(String keyStem, byte[] bytes, String contentType) {
    String key = ContentAddressedKey.of(keyStem, bytes);
    try {
      s3Client.putObject(
          PutObjectRequest.builder().bucket(bucket).key(key).contentType(contentType).build(),
          RequestBody.fromBytes(bytes));
    } catch (RuntimeException exception) {
      throw new ImageStoreException("이미지 저장소 업로드가 실패했다 — key=%s".formatted(key), exception);
    }
    return key;
  }
}
