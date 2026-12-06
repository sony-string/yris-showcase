package com.yris.admin.common.pipeline;

import java.util.ArrayList;
import java.util.List;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.AwsVpcConfiguration;
import software.amazon.awssdk.services.ecs.model.ContainerOverride;
import software.amazon.awssdk.services.ecs.model.NetworkConfiguration;
import software.amazon.awssdk.services.ecs.model.RunTaskRequest;
import software.amazon.awssdk.services.ecs.model.RunTaskResponse;
import software.amazon.awssdk.services.ecs.model.TaskOverride;

/**
 * 잡 발주 = ECS 태스크 하나를 띄우는 것. 파라미터는 <strong>명령줄 인자 한 채널</strong>로만 보낸다.
 *
 * <p>파이프라인 CLI는 인자와 환경변수를 함께 읽고 인자를 우선하지만, 그렇다고 두 채널로 같은 값을 보내지는 않는다 — 병용하면 «지금 도는 잡이 어느 값을 봤는가»가
 * 우선순위 규칙을 해석해야 하는 문제가 되고, 진단만 어려워진다. 엔트리포인트는 태스크 정의가 들고 있으므로 여기서 보내는 배열은 플래그부터 시작한다.
 *
 * <p><strong>접수는 예외가 없는 것만으로 성립하지 않는다.</strong> ECS는 배치 실패를 응답 안의 실패 목록으로 돌려주므로, 그것을 보지 않으면 «태우지
 * 못했는데 200을 낸» 발주가 생긴다. 태스크가 하나도 뜨지 않은 응답도 같게 취급한다.
 */
public class EcsPipelineJobLauncher implements PipelineJobLauncher {

  private final EcsClient ecsClient;
  private final PipelineRunTaskProperties properties;

  public EcsPipelineJobLauncher(EcsClient ecsClient, PipelineRunTaskProperties properties) {
    this.ecsClient = ecsClient;
    this.properties = properties;
  }

  @Override
  public void launch(PipelineJobLaunch launch) {
    RunTaskResponse response;
    try {
      response = ecsClient.runTask(runTaskRequest(launch));
    } catch (RuntimeException exception) {
      throw new PipelineJobLaunchException(
          "anime %d 잡 발주가 접수되지 않았다".formatted(launch.animeId()), exception);
    }
    if (!response.failures().isEmpty()) {
      throw new PipelineJobLaunchException(
          "anime %d 잡 발주가 거절됐다: %s".formatted(launch.animeId(), response.failures()), null);
    }
    if (response.tasks().isEmpty()) {
      throw new PipelineJobLaunchException(
          "anime %d 잡 발주에 태스크가 하나도 뜨지 않았다".formatted(launch.animeId()), null);
    }
  }

  private RunTaskRequest runTaskRequest(PipelineJobLaunch launch) {
    RunTaskRequest.Builder request =
        RunTaskRequest.builder()
            .cluster(properties.cluster())
            .taskDefinition(properties.taskDefinition())
            .overrides(
                TaskOverride.builder()
                    .containerOverrides(
                        ContainerOverride.builder()
                            .name(properties.containerName())
                            .command(command(launch))
                            .build())
                    .build());
    if (properties.launchType() != null && !properties.launchType().isBlank()) {
      request.launchType(properties.launchType());
    }
    // 서브넷이 없으면 네트워크 구성을 아예 보내지 않는다 — 빈 구성을 보내면 실행 기반이
    // 「서브넷이 비었다」로 거절하는데, 그 오류는 「구성을 주입받지 못했다」는 사실을 가린다.
    if (!properties.subnets().isEmpty()) {
      request.networkConfiguration(
          NetworkConfiguration.builder()
              .awsvpcConfiguration(
                  AwsVpcConfiguration.builder()
                      .subnets(properties.subnets())
                      .securityGroups(properties.securityGroups())
                      .assignPublicIp(properties.assignPublicIp())
                      .build())
              .build());
    }
    return request.build();
  }

  /**
   * 명령줄 인자 조립 — 값이 없는 파라미터는 <strong>플래그째 빼</strong> 파이프라인이 자기 기본값을 쓰게 한다.
   *
   * <p>빈 값을 보내는 것과 안 보내는 것은 다른 뜻이다. 구간을 빈 값으로 보내면 «구간 없는 잡»으로 읽힐 수 있고, 명령 범위를 빈 값으로 보내면 «소화할 명령이
   * 없다»가 되어 미소화 명령 전부를 소화하는 기본 동작이 사라진다.
   */
  private static List<String> command(PipelineJobLaunch launch) {
    List<String> command = new ArrayList<>();
    command.add("--job-type");
    command.add(launch.jobType());
    command.add("--anime-id");
    command.add(Long.toString(launch.animeId()));
    if (launch.episodeRange() != null) {
      command.add("--episode-range");
      command.add("%d-%d".formatted(launch.episodeRange().start(), launch.episodeRange().end()));
    }
    if (!launch.commandScope().isEmpty()) {
      command.add("--command-scope");
      command.add(String.join(",", launch.commandScope()));
    }
    if (launch.requestedBy() != null && !launch.requestedBy().isBlank()) {
      command.add("--requested-by");
      command.add(launch.requestedBy());
    }
    return List.copyOf(command);
  }
}
