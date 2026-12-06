package com.yris.admin.common.pipeline;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import software.amazon.awssdk.services.ecs.model.AssignPublicIp;

/**
 * 잡을 어디에 태우는가 — <strong>값은 인프라가 소유한다</strong>.
 *
 * <p>코드에 기본값을 두지 않는다. 클러스터·태스크 정의·컨테이너 이름·네트워크 구성은 배포 환경마다 다르고, 코드가 그럴듯한 기본값을 들고 있으면 주입 누락이 «엉뚱한 곳에
 * 태우는 성공»으로 나타난다. 비어 있으면 첫 발주가 실행 기반의 오류로 시끄럽게 실패하는 편이 낫다.
 *
 * @param cluster 잡 태스크가 도는 ECS 클러스터
 * @param taskDefinition 파이프라인 태스크 정의 — 엔트리포인트는 이 정의가 들고 있다(그래서 어드민이 보내는 명령 배열은 플래그부터 시작한다)
 * @param containerName 파라미터를 덮어쓸 컨테이너 이름. 태스크 정의의 컨테이너 이름과 글자 단위로 같아야 하며, 어긋나면 덮어쓰기가 <strong>조용히
 *     무시</strong>되고 잡이 파라미터 없이 돈다
 * @param launchType 실행 유형. 비워 두면 보내지 않고 클러스터의 기본 용량 공급자 전략을 따른다
 * @param subnets awsvpc 네트워크 구성의 서브넷
 * @param securityGroups awsvpc 네트워크 구성의 보안 그룹
 * @param assignPublicIp awsvpc 네트워크 구성의 공인 IP 할당({@code ENABLED}·{@code DISABLED}). NAT 없는 퍼블릭
 *     서브넷에서 태우면 {@code ENABLED}여야 ECR·외부 API에 닿는다. 비우면 {@code DISABLED} — ECS 자체 기본값과 같아 «안 보낸 것»과
 *     동작이 같다
 * @param region 실행 기반이 있는 리전 — 자격증명은 기본 체인이 풀지만 리전은 로컬에서 못 찾는 경우가 흔해 명시로 받는다
 */
@ConfigurationProperties("admin.pipeline.run-task")
public record PipelineRunTaskProperties(
    String cluster,
    String taskDefinition,
    String containerName,
    String launchType,
    List<String> subnets,
    List<String> securityGroups,
    AssignPublicIp assignPublicIp,
    String region) {

  public PipelineRunTaskProperties {
    subnets = subnets == null ? List.of() : List.copyOf(subnets);
    securityGroups = securityGroups == null ? List.of() : List.copyOf(securityGroups);
    assignPublicIp = assignPublicIp == null ? AssignPublicIp.DISABLED : assignPublicIp;
  }
}
