package com.cosmos.cosmos_backend.approach.worker;

import com.cosmos.cosmos_backend.approach.config.EvaluationMqProperties;
import com.cosmos.cosmos_backend.approach.domain.EvaluationFailureCode;
import com.cosmos.cosmos_backend.approach.service.SolutionEvaluationExecutionService;
import com.cosmos.cosmos_backend.common.exception.BusinessException;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 만료되거나 거절된 평가 요청(DLQ)을 받아 작업을 실패 처리하는 소비자. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "evaluation.mq", name = "enabled", havingValue = "true")
public class EvaluationDlqConsumer {

    private final SolutionEvaluationExecutionService executionService;
    private final EvaluationMqProperties properties;

    @RabbitListener(queues = "${evaluation.mq.request-dlq:evaluation.request.dlq}",
            containerFactory = "evaluationResultListenerFactory")
    public void onMessage(Message message, Channel channel) throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();

        // 1. 본문은 읽을 수 없을 수 있으므로 헤더에서 taskId를 읽음 (없으면 버리고 안전망이 처리)
        Object header = message.getMessageProperties().getHeader("taskId");
        if (!(header instanceof Number taskId)) {
            log.error("DLQ 메시지에 taskId 헤더가 없어 버림");
            channel.basicAck(tag, false);
            return;
        }

        // 2. DLQ로 온 이유를 실패 코드로 바꿈 (거절이면 REJECTED, 만료 등 나머지는 UNAVAILABLE)
        String reason = deathReason(message);
        EvaluationFailureCode code = "rejected".equals(reason)
                ? EvaluationFailureCode.AI_REQUEST_REJECTED
                : EvaluationFailureCode.AI_SERVER_UNAVAILABLE;

        // 3. 실패 처리가 끝났으면 ACK, DB 장애로 못 했으면 되돌려 다시 받음
        if (process(taskId.longValue(), code, "request_" + reason)) {
            channel.basicAck(tag, false);
        } else {
            channel.basicNack(tag, false, true);
        }
    }

    // RabbitMQ가 붙인 x-death 헤더에서 이유(expired, rejected)를 읽음
    private String deathReason(Message message) {
        List<Map<String, ?>> deaths = message.getMessageProperties().getXDeathHeader();
        if (deaths == null || deaths.isEmpty()) {
            return "unknown";
        }
        return String.valueOf(deaths.get(0).get("reason"));
    }

    // 작업을 실패 처리 (일시 오류는 정해진 횟수까지 재시도). 더 할 일이 없으면 true
    private boolean process(Long taskId, EvaluationFailureCode code, String reason) {
        for (int attempt = 1; attempt <= properties.resultMaxAttempts(); attempt++) {
            try {
                executionService.recordFailure(taskId, code, reason);
                return true;
            } catch (BusinessException e) {
                // 작업이 없는 경우 등은 다시 해도 같은 결과
                log.error("DLQ 작업을 처리할 수 없어 버림: taskId={}", taskId, e);
                return true;
            } catch (Exception e) {
                log.warn("DLQ 실패 처리 오류: taskId={}, attempt={}", taskId, attempt, e);
            }
        }
        return false;
    }
}
