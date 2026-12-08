package com.cosmos.cosmos_backend.approach.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.cosmos.cosmos_backend.approach.config.EvaluationWorkerConfig;
import com.cosmos.cosmos_backend.approach.service.SolutionEvaluationRelayService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class EvaluationSafetyNetTest {

    private final SolutionEvaluationRelayService relayService = mock(SolutionEvaluationRelayService.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EvaluationWorkerConfig.class, EvaluationSafetyNet.class)
            .withBean(SolutionEvaluationRelayService.class, () -> relayService);

    @Test
    void runOnce_failsEveryExpiredTask_evenWhenOneFails() {
        // Given
        when(relayService.findExpiredProcessingIds()).thenReturn(List.of(1L, 2L));
        doThrow(new IllegalStateException("일시 오류")).when(relayService).failExpiredProcessing(1L);

        // When
        new EvaluationSafetyNet(relayService, null).runOnce();

        // Then
        verify(relayService).failExpiredProcessing(2L);
    }

    @Test
    void safetyNet_isNotRegistered_whenMqIsDisabled() {
        runner.withPropertyValues("evaluation.mq.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(EvaluationSafetyNet.class));
    }

    @Test
    void safetyNet_isRegistered_whenMqIsEnabled() {
        runner.withPropertyValues("evaluation.mq.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(EvaluationSafetyNet.class));
    }
}
