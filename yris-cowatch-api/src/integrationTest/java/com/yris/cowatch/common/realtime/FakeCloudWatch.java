package com.yris.cowatch.common.realtime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.CompletableFuture;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.services.cloudwatch.CloudWatchAsyncClient;
import software.amazon.awssdk.services.cloudwatch.model.PutMetricDataRequest;
import software.amazon.awssdk.services.cloudwatch.model.PutMetricDataResponse;

/** 가짜 CloudWatch 클라이언트 — 보내기는 늘 성공으로 끝난다. 가져오기로만 쓴다(애노테이션이 없어 앱이 훑어 가지 않는다). */
class FakeCloudWatch {

  @Bean
  CloudWatchAsyncClient fakeCloudWatchAsyncClient() {
    CloudWatchAsyncClient client = mock(CloudWatchAsyncClient.class);
    when(client.putMetricData(any(PutMetricDataRequest.class)))
        .thenReturn(CompletableFuture.completedFuture(PutMetricDataResponse.builder().build()));
    return client;
  }
}
