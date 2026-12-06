package com.yris.admin.common.config;

import com.yris.admin.common.pipeline.EcsPipelineJobLauncher;
import com.yris.admin.common.pipeline.PipelineJobLauncher;
import com.yris.admin.common.pipeline.PipelineRunTaskProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ecs.EcsClient;

/**
 * 잡을 태우는 실행 기반 배선.
 *
 * <p>전용 어댑터 레이어를 두지 않는다 — 클라이언트 빈만 여기 두고 창구 구현이 그것을 직접 부른다. 커버 업로드가 객체 저장소를 다루는 방식과 같은 모양이다.
 *
 * <p><strong>테스트는 클라이언트를 가짜로 갈아 끼운다.</strong> 그래서 여기 있는 것은 «어디에 어떤 자격증명으로»뿐이고, 파라미터 조립 규칙은 {@code
 * common/pipeline}이 진다 — 실행 기반이 바뀌어도 고칠 파일이 이 하나로 남는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PipelineRunTaskProperties.class)
public class PipelineRunTaskConfig {

  /** 자격증명은 기본 체인이 푼다 — 배포에서는 태스크 역할이고, 로컬에서는 개발자 프로파일이다. */
  @Bean
  EcsClient ecsClient(PipelineRunTaskProperties properties) {
    return EcsClient.builder().region(Region.of(properties.region())).build();
  }

  @Bean
  PipelineJobLauncher pipelineJobLauncher(
      EcsClient ecsClient, PipelineRunTaskProperties properties) {
    return new EcsPipelineJobLauncher(ecsClient, properties);
  }
}
