package com.cosmos.cosmos_backend.approach.worker;

import com.cosmos.cosmos_backend.approach.config.EvaluationMqProperties;
import com.cosmos.cosmos_backend.approach.service.SolutionEvaluationRelayService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 결과가 오지 않는 PROCESSING 작업을 주기적으로 실패 처리. MQ를 켰을 때만 등록됨. */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "evaluation.mq", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class EvaluationSafetyNet {

    private final SolutionEvaluationRelayService relayService;
    private final EvaluationMqProperties properties;

    private ScheduledExecutorService executor;

    // 서버가 뜰 때 안전망을 시작
    @PostConstruct
    void start() {
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "evaluation-safety-net");
            thread.setDaemon(true);
            return thread;
        });
        long interval = properties.safetyNetInterval().toMillis();
        executor.scheduleWithFixedDelay(this::runSafely, interval, interval, TimeUnit.MILLISECONDS);
        log.info("평가 안전망 시작: interval={}, failAfter={}", properties.safetyNetInterval(), properties.processingFailAfter());
    }

    // 서버가 내려갈 때 새 실행을 막음
    @PreDestroy
    void stop() {
        if (executor != null) {
            executor.shutdown();
        }
    }

    // 예외가 밖으로 나가면 이후 주기 실행이 멈추므로 여기서 모두 잡음
    private void runSafely() {
        try {
            runOnce();
        } catch (Exception e) {
            log.error("평가 안전망 실행 중 오류", e);
        }
    }

    /** 한 주기: 제한 시간이 지난 PROCESSING을 하나씩 실패 처리. */
    void runOnce() {
        for (Long id : relayService.findExpiredProcessingIds()) {
            try {
                relayService.failExpiredProcessing(id);
            } catch (Exception e) {
                log.error("오래된 PROCESSING 실패 처리 중 오류: taskId={}", id, e);
            }
        }
    }
}
