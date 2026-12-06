package com.yris.admin.common.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.AssignPublicIp;
import software.amazon.awssdk.services.ecs.model.EcsException;
import software.amazon.awssdk.services.ecs.model.Failure;
import software.amazon.awssdk.services.ecs.model.RunTaskRequest;
import software.amazon.awssdk.services.ecs.model.RunTaskResponse;
import software.amazon.awssdk.services.ecs.model.Task;

/**
 * 발주가 실행 기반에 <strong>무엇을 보내는가</strong>.
 *
 * <p>주입받은 설정이 요청의 어느 자리로 가는지, 그리고 «접수됨»의 판정이 무엇인지가 이 클래스의 전부다. 값은 인프라가 소유하므로 여기서는 그 값이 <strong>그대로
 * 실리는지</strong>만 본다 — 코드가 기본값을 채우면 주입 누락이 엉뚱한 곳에 태우는 성공으로 나타난다.
 */
class EcsPipelineJobLauncherTest {

  private static final PipelineRunTaskProperties PROPERTIES =
      new PipelineRunTaskProperties(
          "yris-pipeline",
          "yris-guide-generator:7",
          "run-job",
          "FARGATE",
          List.of("subnet-a", "subnet-b"),
          List.of("sg-a"),
          AssignPublicIp.DISABLED,
          "ap-northeast-2");

  private EcsClient ecsClient;
  private EcsPipelineJobLauncher launcher;

  @BeforeEach
  void createLauncher() {
    ecsClient = Mockito.mock(EcsClient.class);
    launcher = new EcsPipelineJobLauncher(ecsClient, PROPERTIES);
    given(ecsClient.runTask(any(RunTaskRequest.class)))
        .willReturn(RunTaskResponse.builder().tasks(Task.builder().taskArn("arn").build()).build());
  }

  @Nested
  @DisplayName("요청 조립")
  class RequestAssembly {

    /** 컨테이너 이름이 태스크 정의와 어긋나면 덮어쓰기가 조용히 무시되고 잡이 인자 없이 돈다. */
    @Test
    @DisplayName("설정값이 클러스터·태스크 정의·컨테이너·네트워크 자리에 그대로 실린다")
    void carriesConfiguredTarget() {
      launcher.launch(launch(null, List.of()));

      RunTaskRequest request = captured();
      assertThat(request.cluster()).isEqualTo("yris-pipeline");
      assertThat(request.taskDefinition()).isEqualTo("yris-guide-generator:7");
      assertThat(request.launchTypeAsString()).isEqualTo("FARGATE");
      assertThat(request.overrides().containerOverrides()).singleElement();
      assertThat(request.overrides().containerOverrides().getFirst().name()).isEqualTo("run-job");
      assertThat(request.networkConfiguration().awsvpcConfiguration().subnets())
          .containsExactly("subnet-a", "subnet-b");
      assertThat(request.networkConfiguration().awsvpcConfiguration().securityGroups())
          .containsExactly("sg-a");
      assertThat(request.networkConfiguration().awsvpcConfiguration().assignPublicIp())
          .isEqualTo(AssignPublicIp.DISABLED);
    }

    /** NAT 없는 퍼블릭 서브넷에서는 공인 IP가 없으면 잡이 ECR에서 이미지를 못 받아 뜨지도 못한다. */
    @Test
    @DisplayName("공인 IP 할당을 ENABLED로 주입하면 네트워크 구성에 그대로 실린다")
    void carriesAssignPublicIpWhenEnabled() {
      EcsPipelineJobLauncher publicIp =
          new EcsPipelineJobLauncher(
              ecsClient,
              new PipelineRunTaskProperties(
                  "c",
                  "t",
                  "n",
                  null,
                  List.of("subnet-a"),
                  List.of("sg-a"),
                  AssignPublicIp.ENABLED,
                  "ap-northeast-2"));

      publicIp.launch(launch(null, List.of()));

      assertThat(captured().networkConfiguration().awsvpcConfiguration().assignPublicIp())
          .isEqualTo(AssignPublicIp.ENABLED);
    }

    @Test
    @DisplayName("공인 IP 할당을 비우면 DISABLED로 실린다 — 지금까지와 같은 동작")
    void defaultsAssignPublicIpToDisabled() {
      EcsPipelineJobLauncher unset =
          new EcsPipelineJobLauncher(
              ecsClient,
              new PipelineRunTaskProperties(
                  "c",
                  "t",
                  "n",
                  null,
                  List.of("subnet-a"),
                  List.of("sg-a"),
                  null,
                  "ap-northeast-2"));

      unset.launch(launch(null, List.of()));

      assertThat(captured().networkConfiguration().awsvpcConfiguration().assignPublicIp())
          .isEqualTo(AssignPublicIp.DISABLED);
    }

    /** 빈 구성을 보내면 실행 기반이 「서브넷이 비었다」로 거절하는데, 그 오류가 「주입을 못 받았다」는 사실을 가린다. */
    @Test
    @DisplayName("서브넷이 없으면 네트워크 구성과 실행 유형을 아예 보내지 않는다")
    void omitsNetworkConfigurationWhenUnset() {
      EcsPipelineJobLauncher bare =
          new EcsPipelineJobLauncher(
              ecsClient,
              new PipelineRunTaskProperties(
                  "c", "t", "n", "  ", null, null, null, "ap-northeast-2"));

      bare.launch(launch(null, List.of()));

      RunTaskRequest request = captured();
      assertThat(request.networkConfiguration()).isNull();
      assertThat(request.launchTypeAsString()).isNull();
    }

    @Test
    @DisplayName("명령줄 인자는 플래그부터 시작하고 유형·작품·요청자를 싣는다")
    void assemblesArgumentsFromLaunch() {
      launcher.launch(launch(null, List.of()));

      assertThat(command())
          .containsExactly(
              "--job-type", "onboarding", "--anime-id", "21", "--requested-by", "admin-example");
    }

    @Test
    @DisplayName("구간은 시작-끝 한 값으로, 명령 범위는 콤마 연결로 실린다")
    void assemblesOptionalArguments() {
      launcher.launch(launch(new PipelineJobLaunch.EpisodeRange(8, 17), List.of("u1", "u2")));

      assertThat(command())
          .containsSubsequence("--episode-range", "8-17")
          .containsSubsequence("--command-scope", "u1,u2");
    }

    /** 파라미터를 두 채널로 보내면 「지금 도는 잡이 어느 값을 봤나」가 우선순위 해석 문제가 된다. */
    @Test
    @DisplayName("환경변수 채널은 쓰지 않는다")
    void neverUsesTheEnvironmentChannel() {
      launcher.launch(launch(null, List.of()));

      assertThat(captured().overrides().containerOverrides().getFirst().environment()).isEmpty();
    }
  }

  @Nested
  @DisplayName("접수 판정")
  class Acceptance {

    @Test
    @DisplayName("클라이언트 예외는 접수 실패다")
    void translatesClientFailure() {
      willThrow(EcsException.builder().message("throttled").build())
          .given(ecsClient)
          .runTask(any(RunTaskRequest.class));

      assertThatThrownBy(() -> launcher.launch(launch(null, List.of())))
          .isInstanceOf(PipelineJobLaunchException.class);
    }

    /** 예외가 없는 것만으로 접수가 성립하지 않는다 — 실행 기반은 배치 실패를 응답 안의 목록으로 돌려준다. */
    @Test
    @DisplayName("응답에 실패 목록이 있으면 접수 실패다")
    void treatsFailuresAsRejection() {
      given(ecsClient.runTask(any(RunTaskRequest.class)))
          .willReturn(
              RunTaskResponse.builder()
                  .failures(Failure.builder().reason("RESOURCE:MEMORY").build())
                  .build());

      assertThatThrownBy(() -> launcher.launch(launch(null, List.of())))
          .isInstanceOf(PipelineJobLaunchException.class);
    }

    @Test
    @DisplayName("태스크가 하나도 뜨지 않은 응답도 접수 실패다")
    void treatsEmptyTasksAsRejection() {
      given(ecsClient.runTask(any(RunTaskRequest.class)))
          .willReturn(RunTaskResponse.builder().build());

      assertThatThrownBy(() -> launcher.launch(launch(null, List.of())))
          .isInstanceOf(PipelineJobLaunchException.class);
    }
  }

  private static PipelineJobLaunch launch(
      PipelineJobLaunch.EpisodeRange episodeRange, List<String> commandScope) {
    return new PipelineJobLaunch("onboarding", 21L, episodeRange, commandScope, "admin-example");
  }

  private List<String> command() {
    return captured().overrides().containerOverrides().getFirst().command();
  }

  private RunTaskRequest captured() {
    ArgumentCaptor<RunTaskRequest> captor = ArgumentCaptor.forClass(RunTaskRequest.class);
    then(ecsClient).should().runTask(captor.capture());
    return captor.getValue();
  }
}
