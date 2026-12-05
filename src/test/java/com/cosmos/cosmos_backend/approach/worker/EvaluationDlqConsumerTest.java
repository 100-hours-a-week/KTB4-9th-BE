package com.cosmos.cosmos_backend.approach.worker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.cosmos.cosmos_backend.approach.config.EvaluationMqProperties;
import com.cosmos.cosmos_backend.approach.domain.EvaluationFailureCode;
import com.cosmos.cosmos_backend.approach.service.SolutionEvaluationExecutionService;
import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class EvaluationDlqConsumerTest {

    private static final long TAG = 7L;

    @Mock
    private SolutionEvaluationExecutionService executionService;

    @Mock
    private Channel channel;

    private EvaluationDlqConsumer consumer;

    @BeforeEach
    void setUp() {
        EvaluationMqProperties properties = new EvaluationMqProperties(
                true, "evaluation.request", "evaluation.result", "evaluation.request.dlq", Duration.ofMinutes(5),
                Duration.ofSeconds(10), Duration.ofMinutes(2), Duration.ofSeconds(1), 50, Duration.ofSeconds(5), 2, 10, 3, Duration.ofMinutes(7), Duration.ofSeconds(30));
        consumer = new EvaluationDlqConsumer(executionService, properties);
    }

    // 본문은 읽을 수 없는 값, taskId와 x-death 이유는 헤더에 넣음 (null이면 그 헤더를 넣지 않음)
    private Message message(Long taskId, String reason) {
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(TAG);
        if (taskId != null) {
            properties.setHeader("taskId", taskId);
        }
        if (reason != null) {
            properties.setHeader("x-death", List.of(Map.of("reason", reason)));
        }
        return new Message("깨진 본문".getBytes(), properties);
    }

    @Test
    void onMessage_failsAsUnavailable_andAcks_whenRequestExpired() throws IOException {
        // When
        consumer.onMessage(message(5L, "expired"), channel);

        // Then
        verify(executionService).recordFailure(5L, EvaluationFailureCode.AI_SERVER_UNAVAILABLE, "request_expired");
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void onMessage_failsAsRejected_whenRequestWasRejected() throws IOException {
        // When
        consumer.onMessage(message(5L, "rejected"), channel);

        // Then
        verify(executionService).recordFailure(5L, EvaluationFailureCode.AI_REQUEST_REJECTED, "request_rejected");
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void onMessage_failsAsUnavailable_whenDeathHeaderIsMissing() throws IOException {
        // When
        consumer.onMessage(message(5L, null), channel);

        // Then
        verify(executionService).recordFailure(5L, EvaluationFailureCode.AI_SERVER_UNAVAILABLE, "request_unknown");
    }

    @Test
    void onMessage_acksAndSkips_whenTaskIdHeaderIsMissing() throws IOException {
        // When
        consumer.onMessage(message(null, "expired"), channel);

        // Then
        verifyNoInteractions(executionService);
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void onMessage_acksWithoutRetry_whenTaskDoesNotExist() throws IOException {
        // Given
        doThrow(new BusinessException(HttpStatus.NOT_FOUND, "solution_evaluation_not_found"))
                .when(executionService).recordFailure(anyLong(), any(), any());

        // When
        consumer.onMessage(message(5L, "expired"), channel);

        // Then
        verify(executionService, times(1)).recordFailure(anyLong(), any(), any());
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void onMessage_retriesThenAcks_whenFailureIsTemporary() throws IOException {
        // Given
        doThrow(new IllegalStateException("일시 오류")).doNothing()
                .when(executionService).recordFailure(anyLong(), any(), any());

        // When
        consumer.onMessage(message(5L, "expired"), channel);

        // Then
        verify(executionService, times(2)).recordFailure(anyLong(), any(), any());
        verify(channel).basicAck(TAG, false);
    }

    @Test
    void onMessage_nacksWithRequeue_whenFailureCannotBeRecorded() throws IOException {
        // Given
        doThrow(new IllegalStateException("DB 장애")).when(executionService).recordFailure(anyLong(), any(), any());

        // When
        consumer.onMessage(message(5L, "expired"), channel);

        // Then
        verify(executionService, times(3)).recordFailure(anyLong(), any(), any());
        verify(channel).basicNack(TAG, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }
}
