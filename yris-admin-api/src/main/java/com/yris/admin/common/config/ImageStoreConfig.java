package com.yris.admin.common.config;

import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.S3ImageStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * 커버 이미지가 들어가는 객체 저장소 배선.
 *
 * <p>전용 어댑터 레이어를 두지 않는다 — 클라이언트 빈만 여기 두고 service가 직접 부른다({@code backend-module.md} §3 · {@code
 * cross-database.md} §5-3).
 *
 * <p><strong>배선이 서기 전에는 테스트가 이 빈을 가짜로 갈아 끼운다</strong>(SPEC §6). 그래서 여기 있는 것은 «어떤 버킷에 어떤 자격증명으로»뿐이고,
 * 키 규칙·업로드 계약은 {@code common/image}가 진다 — 배선이 확정돼도 바뀌는 것은 이 파일 하나다.
 */
@Configuration(proxyBeanMethods = false)
public class ImageStoreConfig {

  /**
   * 자격증명은 기본 체인이 푼다 — 배포에서는 ECS 태스크 역할이고, 로컬에서는 개발자 프로파일이다.
   *
   * <p>리전을 명시 주입받는 것은 로컬에서 그 체인이 리전을 못 찾는 경우가 흔하기 때문이다. 못 찾으면 «부팅은 되는데 첫 업로드에서 터진다»가 된다.
   */
  @Bean
  S3Client s3Client(@Value("${yris.image-store.region}") String region) {
    return S3Client.builder().region(Region.of(region)).build();
  }

  @Bean
  ImageStore imageStore(S3Client s3Client, @Value("${yris.image-store.bucket}") String bucket) {
    return new S3ImageStore(s3Client, bucket);
  }
}
